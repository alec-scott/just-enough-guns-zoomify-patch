package ttv.migami.jeg.outpost;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.stream.Stream;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.FlakCannonEntity;
import ttv.migami.jeg.vehicle.entity.Mk42Entity;
import ttv.migami.jeg.vehicle.entity.SentryEntity;
import ttv.migami.jeg.vehicle.data.subdata.VehicleType;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.util.PillagerPlayerDamage;
import ttv.migami.jeg.vehicle.util.VehicleWeaponStats;

/** Initial deployments and confirmed losses share the same pads and collision rules. */
final class OutpostVehicles {
    private static final float HIT_CHANCE = 0.30F;
    private static final float DAMAGE_SCALE = 0.30F;
    private static final String NEXT_ACTION = "JegCampNextAction";
    // Server thread only. Retry incomplete sites after ten seconds, without retaining unloaded saves.
    private static final Map<Site, Long> RETRY_AT = new WeakHashMap<>();
    private static final Map<ServerPlayer, Long> NEXT_NOTICE = new WeakHashMap<>();

    private OutpostVehicles() {}

    static void tick(ServerLevel level, Site site, boolean active) {
        if (site.variant == 0 || !site.staffed || level.getDifficulty() == Difficulty.PEACEFUL) return;
        if ((!fleetComplete(site) || !OutpostDefences.complete(site)) && OutpostGuards.canSpawn(level)
                && OutpostRepair.operational(level, site) && level.getGameTime() >= RETRY_AT.getOrDefault(site, 0L)) {
            deployFleet(level, site, false);
            OutpostDefences.deploy(level, site, false);
            if (!fleetComplete(site) || !OutpostDefences.complete(site)) RETRY_AT.put(site, level.getGameTime() + 200);
            else RETRY_AT.remove(site);
        }
        OutpostDefences.tick(level, site);

        UUID id = site.assets.get("sentry");
        if (id == null || !(level.getEntity(id) instanceof SentryEntity sentry)
                || !sentry.entityTags().contains(SentryEntity.OUTPOST_TAG) || sentry.isWrecked()
                || !sentry.isAlive() || sentry.isVehicle() || sentry.isPassenger() || sentry.automatic()
                || !sentry.blockPosition().equals(site.at(29, 1, 29))) return;
        defend(level, site, sentry, 64);
    }

    static void armLookouts(ServerLevel level, Site site) {
        if (site.assets.containsKey("flak_west") && site.assets.containsKey("flak_east")
                || !OutpostGuards.canSpawn(level) || !OutpostRepair.operational(level, site)) return;
        BlockPos west = raisedLookout(level, site, -10) ? site.at(-10, 13, 9) : site.at(-12, 12, 2);
        BlockPos east = raisedLookout(level, site, 58) ? site.at(58, 13, 9) : site.at(60, 12, 2);
        // A loaded roof can defend itself before the entire garrison has loaded.
        if (level.players().stream().noneMatch(p -> p.isAlive() && !p.isSpectator()
                && (OutpostTickets.approaching(site, p) || west.closerThan(p.blockPosition(), FLAK_RANGE + 3)
                || east.closerThan(p.blockPosition(), FLAK_RANGE + 3)))) return;
        deployGuns(level, site, false);
    }

    static void replace(ServerLevel level, Site site) {
        if (!OutpostRepair.operational(level, site) || !OutpostGuards.canSpawn(level)) return;
        if (site.staffed) deployFleet(level, site, true);
        if (site.variant == Outposts.AIRFIELD) deployGuns(level, site, true);
        if (site.staffed) OutpostDefences.deploy(level, site, true);
    }

    private static final List<String> FLEET = List.of("pickup_west", "pickup_east", "yx100", "sentry");
    private static final List<String> AIRFIELD_FLEET = List.of("pickup_west", "pickup_east", "yx100", "sentry",
            "truck_west", "truck_east", "helipad_west", "helipad_east");
    private static final List<String> CLIFF_FLEET = List.of("pickup_a", "pickup_b", "pad_vehicle", "truck",
            "ah6_a", "ah6_b", "mi28");

    private static boolean fleetComplete(Site site) {
        var keys = site.variant == Outposts.CLIFF ? CLIFF_FLEET : site.variant == Outposts.AIRFIELD ? AIRFIELD_FLEET : FLEET;
        return site.assets.keySet().containsAll(keys);
    }

    private static void deployFleet(ServerLevel level, Site site, boolean replacement) {
        var fleet = OutpostFleet.of(site, OutpostRegion.of(level.getBiome(site.center)));
        if (site.variant == Outposts.CLIFF) {
            // The cliff hall's bays face south to the portal (regional contract); helicopters lift through their shafts.
            place(level, site, replacement, "pickup_a", fleet.west(), 36, 20, 0, fleet.primary());
            place(level, site, replacement, "pickup_b", fleet.east(), 43, 20, 0, fleet.secondary());
            place(level, site, replacement, "pad_vehicle", fleet.pad(), 56, 18, 0, null);
            place(level, site, replacement, "truck", ModEntities.TRUCK.get(), 49, 10, 0, fleet.primary());
            place(level, site, replacement, "ah6_a", ModEntities.AH6.get(), 12, 20, 0, null);
            place(level, site, replacement, "ah6_b", ModEntities.AH6.get(), 25, 20, 0, null);
            place(level, site, replacement, "mi28", ModEntities.MI28.get(), 76, 19, 0, null);
            return;
        }
        boolean swap = RandomSource.create(level.getSeed() ^ Mth.getSeed(site.center)).nextBoolean();
        place(level, site, replacement, "pickup_west", fleet.west(), 6, 40, 180,
                swap ? fleet.secondary() : fleet.primary());
        place(level, site, replacement, "pickup_east", fleet.east(), 14, 40, 180,
                swap ? fleet.primary() : fleet.secondary());
        // The saved key identifies the pad even when its model changes.
        place(level, site, replacement, "yx100", fleet.pad(), 34, 25, 0, null);
        place(level, site, replacement, "sentry", ModEntities.SENTRY.get(), 29, 29, 0, null);
        if (site.variant == Outposts.AIRFIELD) {
            place(level, site, replacement, "truck_west", ModEntities.TRUCK.get(), -8, 28, 180, fleet.primary());
            var tank = OutpostDrivers.EAST_TANK;
            place(level, site, replacement, tank.key(), ModEntities.YX100.get(), tank.x(), tank.z(), 0, null);
            for (var bay : OutpostHelicopter.PADS) {
                boolean west = bay == OutpostHelicopter.WEST;
                place(level, site, replacement, bay.key(), west ? ModEntities.AH6.get() : ModEntities.MI28.get(),
                        bay.x(), bay.z(), 180, null);
            }
        }
    }

    // Earlier v3 saves share the profile version but lack the iron footing under the raised deck.
    private static boolean raisedLookout(ServerLevel level, Site site, int x) {
        BlockPos footing = site.at(x, 11, 9);
        return site.profile.version() == 3 && level.hasChunkAt(footing)
                && (level.getBlockState(footing).is(Blocks.IRON_BLOCK)
                || level.getBlockState(footing.above()).is(Blocks.IRON_BLOCK));
    }

    private static void deployGuns(ServerLevel level, Site site, boolean replacement) {
        deployLookout(level, site, replacement, "flak_west", -10, -1, 90);
        deployLookout(level, site, replacement, "flak_east", 58, 1, 270);
    }

    private static void deployLookout(ServerLevel level, Site site, boolean replacement, String key, int x, int side, float yaw) {
        if (site.profile.version() == 3 && !level.hasChunkAt(site.at(x, 11, 9))) return;
        if (raisedLookout(level, site, x)) {
            place(level, site, replacement, key, ModEntities.FLAK.get(), x, 13, 9, yaw, null);
        } else {
            // On the old roof the breech needs an extra quarter block to clear the lamp.
            place(level, site, replacement, key, ModEntities.FLAK.get(), x + 2 * side, 12, 2, side * FLAK_SET_OUT, yaw, null);
        }
    }

    /** How far the flak looks for a hostile aircraft, blocks from the gun. */
    static final double FLAK_RANGE = 192.0D;
    /** An aircraft is fired on only this high above the ground under it, blocks (not one taxiing or landing). */
    static final int FLAK_MIN_HEIGHT = 4;

    /**
     * The flak's crew lays it on the nearest hostile player's aircraft in the air and in sight, renewing the order each
     * camp scan (every {@link Outposts#SCAN_INTERVAL} ticks). Players only: an empty aircraft, one with a creative or
     * allied player aboard, and anything on the ground are left alone.
     */
    static void flak(ServerLevel level, FlakCannonEntity gun) {
        if (!gun.outpostOwned() || gun.isWrecked() || !gun.isAlive() || gun.isVehicle()) return;
        // A regional roof gun fires only on its living operator's order (OutpostDefences).
        if (!OutpostDefences.manned(level, gun)) {
            gun.cancelOrder();
            return;
        }
        VehicleEntity best = null;
        double bestDistance = Double.MAX_VALUE;
        for (ServerPlayer player : level.players()) {
            if (!(player.getRootVehicle() instanceof VehicleEntity ride)) continue;
            double distance = gun.distanceToSqr(ride);
            if (distance < bestDistance && distance <= FLAK_RANGE * FLAK_RANGE
                    && loadedBetween(level, gun.blockPosition(), ride.blockPosition())
                    && hostileAircraft(level, gun, ride) && gun.canSee(ride)) {
                best = ride;
                bestDistance = distance;
            }
        }
        if (best == null) {
            gun.cancelOrder();
            return;
        }
        OutpostReplacements.contact(gun);
        gun.orderPillagerCrewFire(best, Outposts.SCAN_INTERVAL + 5, -1);
    }

    /** A JEG aircraft in the air whose crew is all hostile, visible Survival or Adventure players. */
    static boolean hostileAircraft(ServerLevel level, Entity gun, VehicleEntity ride) {
        VehicleType type = ride.vehicleData().defaults().vehicleType();
        if (type != VehicleType.HELICOPTER && type != VehicleType.AIRCRAFT || !ride.isAlive() || ride.isWrecked()
                || ride.onGround() || ride.isInWater() || ride.getPassengers().isEmpty() || gun.isAlliedTo(ride)) return false;
        for (Entity occupant : ride.getPassengers()) {
            if (!(occupant instanceof ServerPlayer rider) || !hostile(gun, rider)) return false;
        }
        BlockPos below = ride.blockPosition();
        if (!level.hasChunkAt(below)) return false;
        int ground = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                below.getX(), below.getZ());
        return ride.getY() >= ground + FLAK_MIN_HEIGHT;
    }

    private static void place(ServerLevel level, Site site, boolean replacement, String key, EntityType<? extends VehicleEntity> type,
                              int x, int z, float yaw, DyeColor paint) {
        place(level, site, replacement, key, type, x, 1, z, yaw, paint);
    }

    private static void place(ServerLevel level, Site site, boolean replacement, String key, EntityType<? extends VehicleEntity> type,
                              int x, int y, int z, float yaw, DyeColor paint) {
        place(level, site, replacement, key, type, x, y, z, 0.0D, yaw, paint);
    }

    /** How far a lookout's flak sits off its block's centre, outward along the site's x (blocks). */
    static final double FLAK_SET_OUT = 0.25D;

    /** As above, set {@code shiftX} blocks off the pad's centre along the site's x axis (turned with the site). */
    private static void place(ServerLevel level, Site site, boolean replacement, String key, EntityType<? extends VehicleEntity> type,
                              int x, int y, int z, double shiftX, float yaw, DyeColor paint) {
        BlockPos pad = site.at(x, y, z);
        BlockPos step = site.at(x + 1, y, z).subtract(pad);
        placeAt(level, site, replacement, key, type, pad, new Vec3(step.getX() * shiftX, 0.0D, step.getZ() * shiftX),
                yaw + site.rotation.ordinal() * 90F, paint);
    }

    /** A pad given in world space (a cliff ledge or the separate coast battery), with its world facing. */
    static void placeAt(ServerLevel level, Site site, boolean replacement, String key,
                        EntityType<? extends VehicleEntity> type, BlockPos pad, float worldYaw) {
        placeAt(level, site, replacement, key, type, pad, Vec3.ZERO, worldYaw, null);
    }

    private static void placeAt(ServerLevel level, Site site, boolean replacement, String key,
                                EntityType<? extends VehicleEntity> type, BlockPos pad, Vec3 shift, float worldYaw,
                                DyeColor paint) {
        UUID old = site.assets.get(key);
        if (replacement ? old == null || !site.lostAssets.containsKey(old) : old != null) return;
        if (replacement && !level.isPositionEntityTicking(pad)) return;
        if (!level.hasChunkAt(pad) || !level.getBlockState(pad.below()).blocksMotion()) return;
        if (type == ModEntities.MI28.get() || type == ModEntities.AH6.get()) {
            // Existing Airfields can have construction over a formerly empty pad. Never clear it.
            var repair = OutpostRepair.get(level);
            if (repair != null && repair.defeated(site)) return;
            int radius = type == ModEntities.MI28.get() ? 9 : 6;
            var column = new AABB(pad).inflate(radius, 0, radius).expandTowards(0, 17, 0);
            if (!level.isPositionEntityTicking(pad)
                    || !level.hasChunksAt(BlockPos.containing(column.minX, column.minY, column.minZ),
                            BlockPos.containing(column.maxX, column.maxY, column.maxZ))
                    || level.getBlockCollisions(null, column).iterator().hasNext()) return;
            var apron = new AABB(pad).inflate(radius, 0, radius).expandTowards(0, 5, 0);
            if (!level.getEntitiesOfClass(VehicleEntity.class, apron,
                    v -> !v.getUUID().equals(old) || !v.isWrecked() || site.lostAssets.get(old)).isEmpty()) return;
        }
        VehicleEntity vehicle = type.create(level, EntitySpawnReason.STRUCTURE);
        if (vehicle == null) return;
        vehicle.snapTo(pad, worldYaw, 0);
        if (shift.lengthSqr() > 0.0D) vehicle.setPos(vehicle.position().add(shift));
        vehicle.refreshDimensions();
        // Some hulls extend below their origin. Seat the collision box on the floor.
        double lift = pad.getY() - vehicle.getBoundingBox().minY;
        if (lift > 0) vehicle.setPos(vehicle.position().add(0, lift, 0));
        AABB box = vehicle.getBoundingBox();
        AABB barrel = null;
        if (vehicle instanceof Mk42Entity gun && site.profile.batteryLayout().filter(CoastalBatteryLayout::enclosed)
                .stream().flatMap(layout -> layout.mounts().stream()).anyMatch(mount -> mount.key().equals(key))) {
            if (!level.isPositionEntityTicking(pad)) return;
            // The full picking box projects the gunhouse width through the narrow embrasure.
            Vec3 forward = Vec3.directionFromRotation(0, worldYaw);
            box = AABB.ofSize(gun.position().add(0, 2.21, 0), 4.98, 4.42, 4.98)
                    .expandTowards(forward.scale(-0.8D));
            barrel = new AABB(gun.position().add(0, 2.16, 0), gun.muzzle(1.0F)).inflate(0.36D);
            gun.installCasemate(pad);
        }
        AABB extent = barrel == null ? box : box.minmax(barrel);
        if (!level.hasChunksAt(BlockPos.containing(extent.minX, extent.minY, extent.minZ),
                BlockPos.containing(extent.maxX, extent.maxY, extent.maxZ))
                || !level.getWorldBorder().isWithinBounds(extent)) return;
        if (replacement && !site.lostAssets.get(old) && level.getEntity(old) instanceof VehicleEntity wreck) {
            // A live original always wins. Only clear this slot's own unoccupied wreck on its pad.
            if (!wreck.isWrecked()) return;
            if (!wreck.isVehicle() && !wreck.isPassenger() && !wreck.isSlung()
                    && wreck.getBoundingBox().intersects(box)) wreck.discard();
        }
        if (occupied(level, vehicle, box) || barrel != null && occupied(level, vehicle, barrel)) return;
        if (key.equals(OutpostDrivers.EAST_TANK.key())) {
            for (var weapon : vehicle.vehicleData().defaults().weapons()) {
                var stats = VehicleWeaponStats.get(weapon.weaponId());
                if (stats != null) vehicle.addAmmoForAi(weapon.ammoId(), stats.magazineSize());
            }
            vehicle.reloadAiVehicleWeapons();
        }
        if (paint != null) vehicle.setPaint(paint);
        vehicle.addTag(vehicle instanceof SentryEntity ? SentryEntity.OUTPOST_TAG
                : vehicle instanceof FlakCannonEntity ? FlakCannonEntity.OUTPOST_TAG : "jeg_outpost_vehicle");
        if (level.addFreshEntity(vehicle)) {
            OutpostSites.get(level).deployed(site, key, vehicle.getUUID());
        }
    }

    private static boolean occupied(ServerLevel level, VehicleEntity vehicle, AABB box) {
        return !level.noCollision(vehicle, box)
                || !level.getEntities(vehicle, box, e -> e.isAlive() && !e.isSpectator()).isEmpty();
    }

    /** A regional yard's other sentries: they fire under the same orders and leave the approach alarm to the first. */
    static void defendExtra(ServerLevel level, Site site, SentryEntity sentry) {
        var visible = targets(level, site, sentry, 64).toList();
        if (visible.isEmpty()) {
            sentry.cancelOrder();
            return;
        }
        order(level, sentry, visible);
    }

    private static void order(ServerLevel level, SentryEntity sentry, List<ServerPlayer> visible) {
        long now = level.getGameTime();
        var data = sentry.getPersistentData();
        if (now < data.getLongOr(NEXT_ACTION, 0L)) return;
        ServerPlayer player = visible.stream().min(Comparator.comparingDouble(p -> sentry.distanceToSqr(p))).orElseThrow();
        data.putLong(NEXT_ACTION, now + SENTRY_BURST_INTERVAL);
        // A burst from its own 7.62 mm at the player (or the vehicle they ride), then a pause while the gunner re-lays.
        sentry.orderPillagerCrewFire(player.getRootVehicle(), SENTRY_BURST_INTERVAL, SENTRY_BURST_ROUNDS);
    }

    private static void defend(ServerLevel level, Site site, SentryEntity sentry, int radius) {
        long now = level.getGameTime();
        var visible = targets(level, site, sentry, radius).toList();
        // A skipped camp scan (empty area or unloaded site) also ends an approach.
        if (visible.stream().anyMatch(Entity::isPassenger)) {
            boolean arrived = site.lastVehicleContact < 0 || now - site.lastVehicleContact > Outposts.SCAN_INTERVAL;
            site.lastVehicleContact = now;
            if (arrived && now >= site.readyAt) OutpostGuards.alert(level, site);
        } else {
            site.lastVehicleContact = -1;
        }
        if (visible.isEmpty()) {
            sentry.cancelOrder();
            return;
        }
        order(level, sentry, visible);
    }

    /** The outpost sentry's bursts: rounds each, and ticks from one to the next. */
    static final int SENTRY_BURST_ROUNDS = 4;
    static final int SENTRY_BURST_INTERVAL = 30;
    /** How long a mounted guard holds the trigger each time it sees its target, ticks. */
    static final int MOUNTED_BURST_TICKS = 14;

    static void defendMounted(ServerLevel level, Site site, Pillager guard) {
        ServerPlayer player = targets(level, site, guard, 64)
                .min(Comparator.comparingDouble(p -> guard.distanceToSqr(p))).orElse(null);
        if (player == null) return;
        defendMounted(level, guard, player);
    }

    static boolean respond(ServerLevel level, Site site, Pillager guard, ServerPlayer player) {
        if (!visible(level, site, guard, player, 64)) return false;
        defendMounted(level, guard, player);
        return true;
    }

    private static void defendMounted(ServerLevel level, Pillager guard, ServerPlayer player) {
        if (level.getDifficulty() == Difficulty.PEACEFUL || !(guard.getVehicle() instanceof VehicleEntity vehicle)
                || vehicle.getControllingPassenger() != guard) return;
        guard.lookAt(EntityAnchorArgument.Anchor.EYES, player.getEyePosition());
        // The vehicle's own weapons, through its ordinary fire path (VehicleEntity#outpostCrewEngage).
        if (vehicle.outpostCrewEngage(player.getRootVehicle(), MOUNTED_BURST_TICKS)) return;
        // An unarmed vehicle (the trucks): the guard leans out with its crossbow instead.
        guard.swing(InteractionHand.MAIN_HAND, true);
        level.playSound(null, guard.blockPosition(), SoundEvents.CROSSBOW_SHOOT, SoundSource.HOSTILE, 1F, 1F);
        if (player.getVehicle() instanceof VehicleEntity ride) {
            float before = ride.vehicleHealth();
            applyEvent(level, guard, player);
            float loss = before - ride.vehicleHealth();
            long now = level.getGameTime();
            // Several drivers can respond together. A miss must not overwrite a recent HP change.
            if (loss > 0 || now >= NEXT_NOTICE.getOrDefault(player, 0L)) {
                var vehicleId = BuiltInRegistries.ENTITY_TYPE.getKey(vehicle.getType());
                var notice = Component.empty().append(guard.getType().getDescription()).append(" Ã‚Â· ")
                        .append(Component.translatable(vehicleId.toLanguageKey("vehicle", "short")));
                if (loss > 0) {
                    notice.append(Component.literal(String.format(java.util.Locale.ROOT, " Ã¢Ë†â€™%.1f HP", loss))
                            .withStyle(ChatFormatting.RED));
                    player.connection.send(new ClientboundSoundPacket(SoundEvents.SHIELD_BLOCK, SoundSource.HOSTILE,
                            player.getX(), player.getY(), player.getZ(), .35F, 1.25F, level.getRandom().nextLong()));
                }
                player.sendSystemMessage(notice, true);
                NEXT_NOTICE.put(player, now + 40);
            }
        } else {
            applyEvent(level, guard, player);
        }
    }

    private static Stream<ServerPlayer> targets(ServerLevel level, Site site, Entity actor, int radius) {
        return level.players().stream().filter(p -> visible(level, site, actor, p, radius));
    }

    static boolean visible(ServerLevel level, Site site, Entity actor, ServerPlayer p, int radius) {
        return hostile(actor, p) && !p.isVehicle() && site.within(p.blockPosition(), radius)
                && actor.distanceToSqr(p) <= SentryEntity.SEARCH_RANGE * SentryEntity.SEARCH_RANGE
                && (!p.isPassenger() || eligibleRide(site, actor, p, radius))
                && loadedBetween(level, actor.blockPosition(), p.blockPosition())
                && (actor instanceof SentryEntity sentry ? sentry.canSee(p)
                        : actor instanceof Pillager guard && guard.canAttack(p) && guard.hasLineOfSight(p));
    }

    static boolean hostile(Entity actor, ServerPlayer player) {
        return player.isAlive() && !player.isCreative() && !player.isSpectator() && !player.isInvisible()
                && !actor.isAlliedTo(player);
    }

    static boolean eligibleRide(Site site, Entity actor, ServerPlayer player, int radius) {
        if (!(player.getVehicle() instanceof VehicleEntity ride) || !ride.isAlive() || ride.isWrecked()
                || ride.isPassenger() || ride == actor.getRootVehicle() || actor.isAlliedTo(ride)
                || !site.within(ride.blockPosition(), radius)) return false;
        // Occupancy, not the original asset tag, decides whether a captured vehicle is hostile.
        for (Entity occupant : ride.getPassengers()) {
            if (!(occupant instanceof ServerPlayer other) || !hostile(actor, other)) return false;
        }
        return true;
    }

    private static void applyEvent(ServerLevel level, Entity actor, ServerPlayer player) {
        if (!hits(level.getRandom().nextFloat())) return;
        float damage = scaledDamage(VehicleWeaponStats.get(SentryEntity.MG_WEAPON).damage());
        var source = level.damageSources().thrown(actor, actor);
        if (player.getVehicle() instanceof VehicleEntity ride) {
            // The direct HP path avoids passenger leak. Never trigger a destruction blast in the yard.
            float loss = Math.min(damage, ride.vehicleHealth() - 1F);
            if (loss > 0 && ride.hurtWithRepairTool(source, loss)) {
                Vec3 impact = ride.getBoundingBox().getCenter();
                level.sendParticles(ParticleTypes.ELECTRIC_SPARK, impact.x, ride.getBoundingBox().maxY,
                        impact.z, 10, .35, .15, .35, .1);
            }
        } else if (!player.isPassenger()) {
            PillagerPlayerDamage.shot(actor).hurt(player, source, damage);
        }
    }

    // LevelReader expects ordered corners, including when the player is north or west of the pad.
    static boolean loadedBetween(ServerLevel level, BlockPos a, BlockPos b) {
        return level.hasChunksAt(Math.min(a.getX(), b.getX()), Math.min(a.getZ(), b.getZ()),
                Math.max(a.getX(), b.getX()), Math.max(a.getZ(), b.getZ()));
    }

    static boolean hits(float roll) {
        return roll < HIT_CHANCE;
    }

    static float scaledDamage(float damage) {
        return damage * DAMAGE_SCALE;
    }
}
