package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.gamerules.GameRules;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.faction.GunnerMobSpawner;
import ttv.migami.jeg.faction.GunnerProgression;
import ttv.migami.jeg.init.ModDataComponents;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.mixin.MobAccessor;
import ttv.migami.jeg.outpost.OutpostSites.Site;

final class OutpostGuards {
    static final String MARK = "jeg_outpost_guard";
    private static final int AIR_RANGE = 128;
    private static final int GROUND_RANGE = 64;
    private static final int RETAIN = 8;
    private static final int ALERT = 600;
    private static final int COOLDOWN = 1200;

    private OutpostGuards() {}

    static void registerDamageEvents() {
        OutpostDrivers.register();
        // A stroll can start between site scans. Strip it before the first AI tick, including on reload.
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof VehicleEntity vehicle) OutpostReplacements.loaded(vehicle);
            if (entity instanceof Pillager guard && guard.entityTags().contains(MARK)) {
                if (guard.entityTags().contains(OutpostFinalStand.MARK)
                        && level == level.getServer().overworld()
                        && !OutpostSites.get(level).guards.containsKey(guard.getUUID())) {
                    guard.discard();
                    return;
                }
                ((MobAccessor) guard).jeg$getGoalSelector().removeAllGoals(goal -> goal.getClass() == RandomStrollGoal.class);
            }
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, dealt, blocked) -> {
            if (!blocked && dealt > 0) hit(entity, source);
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            hit(entity, source);
            if (entity instanceof Pillager guard && guard.level() instanceof ServerLevel level
                    && guard.entityTags().contains(MARK)) OutpostReinforcements.died(level, guard);
        });
    }

    private static void hit(LivingEntity entity, DamageSource source) {
        if (!(entity instanceof Pillager) || !(entity.level() instanceof ServerLevel level)
                || !Outposts.enabled(level)) return;
        for (Site site : OutpostSites.get(level).loaded) {
            boolean member = entity.entityTags().contains(MARK) && site.homes.containsKey(entity.getUUID());
            if (member) OutpostReplacements.activity(level, site);
            if (!(source.getEntity() instanceof ServerPlayer player) || player.isSpectator() || player.isCreative()
                    || entity.isAlliedTo(player)) continue;
            if (site.variant > 0 && site.center.closerThan(entity.blockPosition(), 64)
                    && site.within(player.blockPosition(), 65)) {
                OutpostReplacements.activity(level, site);
                site.attacker = player.getUUID();
                site.attackedUntil = level.getGameTime() + ALERT;
            }
            if (member) {
                // A damage alarm still calls every guard to defend the yard.
                raiseAlarm(level, site);
            }
        }
    }

    static boolean canSpawn(ServerLevel level) {
        return level.getDifficulty() != Difficulty.PEACEFUL && level.getGameRules().get(GameRules.SPAWN_MOBS);
    }

    private static boolean needsStaff(Site site) {
        return !site.staffed || site.variant > 0 && !site.expandedRoster;
    }

    static void staff(ServerLevel level, Site site) {
        if (!canSpawn(level) || !OutpostRepair.operational(level, site)) return;
        boolean legacy = site.variant == 0;
        var homes = posts(site);
        if (site.variant != Outposts.CLIFF && site.profile.batteryLayout().filter(CoastalBatteryLayout::enclosed).isPresent()) {
            BlockPos post = homes.removeLast();
            if (site.staffed && !site.homes.containsValue(post) && !site.vacancies.contains(post)
                    && level.isPositionEntityTicking(post) && freePost(level, post)) {
                spawn(level, site, post, post, homes.size(), false);
                OutpostSites.get(level).setDirty();
            }
        }
        if (!needsStaff(site) || level.getGameTime() < site.nextStaffAttempt) return;
        // Expansion only fills new slots. Existing casualties use the quiet timer.
        int first = site.staffed ? homes.size() - 4 : 0;
        if (!legacy) {
            site.nextStaffAttempt = level.getGameTime() + 100;
            if (!homes.subList(first, homes.size()).stream().allMatch(level::hasChunkAt)) return;
            site.staffAttempts++;
        } else {
            for (BlockPos home : homes) {
                if (!level.hasChunkAt(home) || !clearPost(level, home)) return;
            }
            site.staffed = true;
        }
        OutpostSites.get(level).setDirty();
        for (int slot = first; slot < homes.size(); slot++) {
            BlockPos home = homes.get(slot);
            if (!legacy && (site.homes.containsValue(home) || site.vacancies.contains(home))) continue;
            // A post that is still blocked after two tries (built over, a vehicle parked on it) takes the nearest
            // clear spot instead, so the base keeps its full roster. The slot stays keyed by its post.
            BlockPos post = home;
            if (!legacy && !freePost(level, home)) {
                if (site.staffAttempts < SPARE_POST_ATTEMPT || (post = sparePost(level, home)) == null) continue;
            }
            spawn(level, site, home, post, slot, false);
        }
        if (!legacy && (site.staffAttempts >= 6 || site.homes.values().containsAll(homes.subList(first, homes.size())))) {
            site.staffed = true;
            site.expandedRoster = true;
            for (BlockPos home : homes) {
                if (!site.homes.containsValue(home)) site.vacancies.add(home);
            }
            if (!site.vacancies.isEmpty()) OutpostReplacements.activity(level, site);
        }
    }

    static List<BlockPos> posts(Site site) {
        if (site.variant == Outposts.CLIFF) return List.of(site.at(30, 1, 48), site.at(66, 1, 48),
                site.at(40, 1, 30), site.at(56, 1, 30), site.at(14, 13, 33), site.at(82, 13, 33),
                site.at(30, 19, 41));
        var homes = new ArrayList<>(List.of(site.at(19, 1, 34), site.at(29, 1, 34),
                site.at(16, 1, 19), site.at(32, 1, 19)));
        if (site.variant == Outposts.AIRFIELD)
            homes.addAll(List.of(site.at(6, 1, -2), site.at(42, 1, -2), site.at(-6, 1, 16), site.at(54, 1, 16)));
        if (site.variant > 0)
            homes.addAll(List.of(site.at(11, 1, 15), site.at(37, 1, 15), site.at(11, 1, 33), site.at(37, 1, 33)));
        site.profile.batteryGuardHome().ifPresent(homes::add);
        return homes;
    }

    static boolean spawn(ServerLevel level, Site site, BlockPos home, BlockPos post, int slot, boolean responder) {
        // Structure staff have their own finite roster, independent of the natural mob cap.
        Pillager guard = EntityType.PILLAGER.create(level, EntitySpawnReason.STRUCTURE);
        if (guard == null) return false;
        guard.snapTo(post, site.rotation.ordinal() * 90F, 0);
        if (!level.noCollision(guard)) return false;
        if (site.variant > 0 && !level.getEntities(guard, guard.getBoundingBox(), e -> e.isAlive() && !e.isSpectator()).isEmpty())
            return false;
        if (responder) {
            if (level.players().stream().noneMatch(player -> OutpostFinalStand.hostile(site, guard, player))) return false;
            guard.addTag(OutpostFinalStand.MARK);
        }
        if (site.variant > 0) ((MobAccessor) guard).jeg$getTargetSelector().disableControlFlag(Goal.Flag.TARGET);
        guard.addTag(MARK);
        // GunnerMobSpawner checks this during addFreshEntity, before we can record ownership.
        guard.addTag("jeg_gunner_spawn_checked");
        guard.setPersistenceRequired();
        guard.setCanJoinRaid(false);
        if (site.variant == 0) guard.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.CROSSBOW));
        else equip(guard, OutpostLoadouts.weapon(site, home, slot, responder));
        var sites = OutpostSites.get(level);
        if (site.variant > 0) sites.guards.put(guard.getUUID(), site);
        if (!level.addFreshEntity(guard)) {
            sites.guards.remove(guard.getUUID());
            return false;
        }
        site.homes.put(guard.getUUID(), home);
        if (responder) site.responders.add(guard.getUUID());
        return true;
    }

    /** From this staffing attempt on, a blocked post's guard takes a spare spot near it. */
    static final int SPARE_POST_ATTEMPT = 3;
    /** How far from its post a guard's spare spot may be, blocks. */
    private static final int SPARE_POST_REACH = 3;

    static boolean freePost(ServerLevel level, BlockPos pos) {
        return level.hasChunkAt(pos) && level.getWorldBorder().isWithinBounds(pos) && clearPost(level, pos)
                && level.getEntities((Entity) null,
                EntityType.PILLAGER.getSpawnAABB(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5),
                e -> e.isAlive() && !e.isSpectator()).isEmpty();
    }

    /** The nearest free spot to a blocked post, on its level or a block up or down; null if there is none. */
    static BlockPos sparePost(ServerLevel level, BlockPos home) {
        for (int r = 1; r <= SPARE_POST_REACH; r++) {
            for (int dy : new int[]{0, 1, -1}) {
                for (int dx = -r; dx <= r; dx++) {
                    for (int dz = -r; dz <= r; dz++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                        BlockPos spot = home.offset(dx, dy, dz);
                        if (freePost(level, spot)) return spot;
                    }
                }
            }
        }
        return null;
    }

    private static boolean clearPost(ServerLevel level, BlockPos home) {
        return level.getBlockState(home.below()).blocksMotion()
                && !EntityType.PILLAGER.isBlockDangerous(level.getBlockState(home.below()))
                && clearForGuard(level, home) && clearForGuard(level, home.above())
                && level.noCollision(null, EntityType.PILLAGER.getSpawnAABB(
                        home.getX() + 0.5, home.getY(), home.getZ() + 0.5));
    }

    static ItemStack loadedWeapon(String weapon) {
        var item = ModItems.GUNS.getOrDefault(Reference.id(weapon), ModItems.GUNS.get(Reference.id("combat_pistol"))).get();
        ItemStack stack = new ItemStack(item);
        if (item.usesLoadedAmmo()) stack.set(ModDataComponents.GUN_AMMO.get(), item.getStats().magazineSize());
        return stack;
    }

    private static void equip(Pillager guard, String weapon) {
        ItemStack stack = loadedWeapon(weapon);
        guard.setItemSlot(EquipmentSlot.MAINHAND, stack);
        GunnerProgression.prepareDroppedWeapon(guard, stack);
        GunnerMobSpawner.reassessWeaponGoal(guard);
    }

    private static boolean clearForGuard(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return NaturalSpawner.isValidEmptySpawnBlock(level, pos, state, state.getFluidState(), EntityType.PILLAGER);
    }

    static String status(ServerLevel level, Site site) {
        long now = level.getGameTime();
        long count = site.homes.keySet().stream().map(level::getEntity)
                .filter(e -> e instanceof Pillager && e.isAlive() && e.entityTags().contains(MARK)).count();
        String phase = now < site.alertUntil ? "ALERT " + seconds(site.alertUntil - now)
                : now < site.readyAt ? "RETURN / cooldown " + seconds(site.readyAt - now) : "GUARD";
        return "Outpost " + Outposts.variantName(site.variant) + " " + site.center.toShortString()
                + " | " + phase + " | " + count + " guards loaded | " + site.assets.size() + " assets registered"
                + (site.lostAssets.isEmpty() ? "" : " | " + site.lostAssets.size() + " replacements in "
                        + seconds(Math.max(0, site.replaceAfter - now)))
                + OutpostDrivers.status(site);
    }

    private static String seconds(long ticks) {
        return ((ticks + 19) / 20) + "s";
    }

    static boolean alert(ServerLevel level, Site site) {
        if (!raiseAlarm(level, site)) return false;
        OutpostDrivers.dispatch(level, site);
        return true;
    }

    static boolean raiseAlarm(ServerLevel level, Site site) {
        long now = level.getGameTime();
        OutpostReplacements.activity(level, site);
        if (now < site.readyAt || level.getDifficulty() == Difficulty.PEACEFUL) return false;
        if (site.variant == Outposts.CLIFF && !site.responders.isEmpty() && OutpostRepair.get(level).defeated(site))
            OutpostHelicopter.renewAlert(level, site);
        site.alertUntil = now + ALERT;
        site.readyAt = site.alertUntil + COOLDOWN;
        site.lastContact = now;
        OutpostSites.get(level).setDirty();
        lamp(level, site, true);
        level.playSound(null, site.lamp, SoundEvents.RAID_HORN.value(), SoundSource.HOSTILE, 3F, 1F);
        return true;
    }

    // Change only the existing lamp's state. Never insert power blocks into a modified yard.
    private static void lamp(ServerLevel level, Site site, boolean on) {
        if (!level.hasChunkAt(site.lamp)) return;
        var state = level.getBlockState(site.lamp);
        if (state.is(Blocks.REDSTONE_LAMP) && state.getValue(RedstoneLampBlock.LIT) != on)
            level.setBlock(site.lamp, state.setValue(RedstoneLampBlock.LIT, on), Block.UPDATE_CLIENTS);
    }

    static boolean nearby(ServerLevel level, Site site) {
        return level.players().stream().anyMatch(p -> !p.isSpectator() && p.isAlive()
                && (site.center.closerThan(p.blockPosition(), AIR_RANGE + RETAIN + 1)
                || site.profile.batteryInRange(p.blockPosition(), OutpostDefences.MK42_RANGE)
                || site.variant == Outposts.CLIFF && (site.at(14, 13, 41).closerThan(p.blockPosition(), OutpostDefences.MK42_RANGE)
                || site.at(82, 13, 41).closerThan(p.blockPosition(), OutpostDefences.MK42_RANGE))));
    }

    static void tick(ServerLevel level) {
        var sites = OutpostSites.get(level);
        long now = level.getGameTime();
        for (Site site : List.copyOf(sites.loaded)) {
            if (!level.hasChunkAt(site.center)) continue;
            OutpostReinforcements.checkRoster(level, site);
            OutpostReplacements.scan(level, site);
            boolean nearby = nearby(level, site) || !site.responders.isEmpty()
                    && level.players().stream().anyMatch(player -> OutpostFinalStand.inRange(site, player));
            if (site.variant == Outposts.AIRFIELD) OutpostVehicles.armLookouts(level, site);
            if (nearby && (needsStaff(site) || site.profile.batteryLayout().filter(CoastalBatteryLayout::enclosed).isPresent()))
                staff(level, site);
            boolean active = now < site.alertUntil;
            if (active) {
                if (site.lastContact == 0 || level.players().stream().anyMatch(p -> p.isAlive() && !p.isSpectator()
                        && (site.within(p.blockPosition(), 65) || !site.responders.isEmpty()
                        && OutpostFinalStand.inRange(site, p)))) site.lastContact = now;
                if (now - site.lastContact >= 100) {
                    site.alertUntil = now;
                    site.readyAt = now + COOLDOWN;
                    sites.setDirty();
                    active = false;
                }
            }
            lamp(level, site, active);
            // Roof crews can be ready before the ground roster or its patrol radius.
            if (site.variant > 0 && (!nearby || !site.staffed) && level.getDifficulty() != Difficulty.PEACEFUL
                    && level.players().stream().anyMatch(p -> OutpostTickets.approaching(site, p))
                    && OutpostRepair.operational(level, site)) OutpostDefences.tickFlak(level, site);
            if (!nearby || level.getDifficulty() == Difficulty.PEACEFUL) {
                OutpostPatrol.pause(level, site);
                for (var id : site.homes.keySet()) {
                    if (level.getEntity(id) instanceof Pillager guard && guard.getTarget() instanceof ServerPlayer
                            && !OutpostDrivers.assigned(site, guard)) guard.setTarget(null);
                }
                continue;
            }
            if (site.staffed && site.variant > 0) {
                OutpostVehicles.tick(level, site, active);
                active = now < site.alertUntil;
            }
            if (site.variant > 0) OutpostResponse.scan(level, site);
            if (site.variant != Outposts.CLIFF) OutpostPatrol.scan(level, site, now);
            for (var member : site.homes.entrySet()) {
                if (level.getEntity(member.getKey()) instanceof Pillager guard && guard.isAlive()
                        && guard.entityTags().contains(MARK)) direct(level, site, guard, member.getValue(), active);
            }
        }
    }

    static boolean inSight(ServerLevel level, Site site, Pillager guard, ServerPlayer player) {
        if (!OutpostVehicles.hostile(guard, player) || !guard.canAttack(player)
                || !OutpostVehicles.loadedBetween(level, guard.blockPosition(), player.blockPosition())) return false;
        if (!site.responders.isEmpty() && OutpostFinalStand.hostile(site, guard, player))
            return guard.hasLineOfSight(player);
        int retention = guard.getTarget() == player ? RETAIN : 0;
        int range = GROUND_RANGE + retention;
        BlockPos pos = player.blockPosition();
        if (player.getVehicle() instanceof VehicleEntity ride) {
            if (OutpostVehicles.hostileAircraft(level, guard, ride)) {
                range = AIR_RANGE + retention;
                pos = ride.blockPosition();
            }
            if (!OutpostVehicles.eligibleRide(site, guard, player, range)) return false;
        }
        var post = site.profile.batteryGuardHome().orElse(null);
        if (post != null && post.equals(site.homes.get(guard.getUUID())))
            return post.closerThan(pos, range) && guard.hasLineOfSight(player);
        return (range == GROUND_RANGE + retention ? site.within(pos, range) : site.center.distSqr(pos) <= range * range)
                && guard.hasLineOfSight(player);
    }

    private static void direct(ServerLevel level, Site site, Pillager guard, BlockPos home, boolean active) {
        // Keep vanilla movement and combat goals, but only accept local player targets.
        ((MobAccessor) guard).jeg$getTargetSelector().disableControlFlag(Goal.Flag.TARGET);
        guard.setCanJoinRaid(false);
        var patrol = OutpostPatrol.current(site, guard);
        boolean pier = site.profile.batteryGuardHome().filter(home::equals).isPresent();
        guard.setHomeTo(pier ? home : site.center, patrol != null ? 96 : active ? 64 : 48);
        if (OutpostDrivers.assigned(site, guard)) return;
        if (OutpostResponse.clearTraffic(site, guard)) {
            if (guard.getTarget() != null) guard.setTarget(null);
            return;
        }
        if (OutpostPatrol.recalling(level, site, guard)) return;
        ServerPlayer target = level.players().stream()
                .filter(p -> inSight(level, site, guard, p))
                .min(Comparator.comparingDouble(p -> site.center.distSqr(p.blockPosition()))).orElse(null);
        if (!guard.isWithinHome()) target = null;
        // Hold the gate instead of running into the crew's impact area on foot.
        if (target != null && target.getVehicle() instanceof VehicleEntity ride
                && local(site, ride.blockPosition()).getZ() > 56 && local(site, guard.blockPosition()).getZ() >= 46
                && OutpostResponse.groundPursuit(site, target)) target = null;
        if (target != null) OutpostReplacements.activity(level, site);
        if (guard.getTarget() != target) {
            guard.getNavigation().stop();
            guard.setTarget(target);
        }
        if (OutpostDrivers.clearBay(level, guard) || target != null) return;
        if (patrol != null && patrol.walk(level, guard)) return;

        // Cancel a stale muster route at the post, but let a homeward path finish.
        var navigation = guard.getNavigation();
        if (!active && home.closerToCenterThan(guard.position(), 1.5)) {
            if (!navigation.isDone() && !home.equals(navigation.getTargetPos())) navigation.stop();
            // The usual one-node allowance leaves this guard in the YX-100 sweep. Try one exact step per return.
            if (navigation.isDone() && site.variant == Outposts.POLAR && site.profile.version() == 3
                    && site.profile.region() == OutpostRegion.SNOW && home.equals(site.at(37, 1, 33))
                    && guard.blockPosition().equals(site.at(36, 1, 33))
                    && !guard.getUUID().equals(site.polarStepAttempt)
                    && !site.responders.contains(guard.getUUID())
                    && OutpostFleet.of(site, site.profile.region()).pad() == ModEntities.YX100.get()) {
                var repair = OutpostRepair.get(level);
                if (repair == null || repair.defeated(site) || !freePost(level, home)) return;
                site.polarStepAttempt = guard.getUUID();
                var path = navigation.createPath(home, 0);
                if (path != null && path.canReach() && home.equals(path.getNodePos(path.getNodeCount() - 1)))
                    navigation.moveTo(path, 1.0);
            }
            return;
        }
        if (guard.getUUID().equals(site.polarStepAttempt)) site.polarStepAttempt = null;

        // In Creative the group musters visibly at the gate without attacking the player.
        BlockPos goal = active && guard.isWithinHome() ? muster(site, home) : home;
        // Walk via the yard's walkways: navigation ignores the parked vehicles and the sentry, and a straight
        // line from the gate to an east post runs through the tank pad and the sentry plinth.
        BlockPos next = waypoint(site, guard.blockPosition(), goal);
        boolean last = next.equals(goal);
        if (level.hasChunkAt(next) && (!active || !last || !goal.closerThan(guard.blockPosition(), 2.5))
                && (navigation.isDone() || level.getGameTime() % 40 == 0
                    || !active && !next.equals(navigation.getTargetPos())))
            navigation.moveTo(next.getX() + 0.5, next.getY(), next.getZ() + 0.5, active ? 1.2 : 1.0);
    }

    private static BlockPos muster(Site site, BlockPos home) {
        if (site.variant == Outposts.CLIFF || site.profile.batteryGuardHome().filter(home::equals).isPresent())
            return home;
        BlockPos post = local(site, home);
        if (site.variant > 0 && (post.getX() == 11 || post.getX() == 37))
            return site.at(post.getX() == 11 ? 19 : 29, 1, post.getZ() == 15 ? 38 : 44);
        if (site.variant == Outposts.AIRFIELD) {
            if (post.getZ() < 0) return site.at(post.getX() < 24 ? 19 : 29, 1, 41);
            if (post.getX() < 0 || post.getX() > 47) return site.at(24, 1, post.getX() < 0 ? 38 : 41);
        }
        BlockPos offset = home.subtract(site.center);
        return site.at(24, 1, 40).offset(offset.getX() / 3, 0, offset.getZ() / 3);
    }

    // Template-local walkways shared by every yard: the central walkway x 24..26 inside the gate lane, the north
    // road (z 13..18) and the south road (z 31..36). The tank pad (x 30..38, z 21..29), the sentry plinth (x 28..30,
    // z 28..30) and the pickup bays (z 37..43) lie off them.
    private static final int WALK_X = 25;
    private static final int NORTH_Z = 17;
    private static final int SOUTH_Z = 34;

    /**
     * The next point toward {@code goal} along the walkways, in world coordinates. Each waypoint lies in the region
     * the following step starts from, so the route advances from the guard's position alone with no saved state.
     */
    static BlockPos waypoint(Site site, BlockPos from, BlockPos goal) {
        if (site.variant == Outposts.CLIFF || site.profile.batteryGuardHome().filter(goal::equals).isPresent())
            return goal;
        BlockPos g = local(site, from);
        BlockPos dest = local(site, goal);
        int target = band(dest);
        int here = band(g);
        if (site.variant == Outposts.AIRFIELD && here == 0) {
            // The north wall is solid. Use the side openings at z 14..17 in both directions.
            if (dest.getZ() < 0) {
                int side = dest.getX() < 24 ? -4 : 52;
                if (g.getZ() < 0 && (g.getX() < 24) == (dest.getX() < 24)) return goal;
                if (Math.abs(g.getX() - side) > 1) return site.at(side, 1, 16);
                return site.at(side, 1, -2);
            }
            if (g.getZ() < 0) {
                int side = g.getX() < 24 ? -4 : 52;
                if (Math.abs(g.getX() - side) > 1) return site.at(side, 1, -2);
                return site.at(side, 1, 16);
            }
            if (g.getZ() < 14 && (g.getX() < 0 || g.getX() > 47))
                return site.at(g.getX() < 0 ? -4 : 52, 1, 16);
        }
        if (target < 0 || here == target) return goal;
        int x = g.getX(), z = g.getZ();
        if (walkway(g)) {
            if (target == 2) return goal;
            return site.at(WALK_X, 1, target == 0 ? NORTH_Z : SOUTH_Z);
        }
        if (here == 0) return site.at(WALK_X, 1, NORTH_Z);
        if (here == 1) return site.at(WALK_X, 1, SOUTH_Z);
        // Off the walkways: step straight onto the nearest road or the walkway, never across the pad or sentry.
        if (z >= 37) return site.at(x, 1, SOUTH_Z);
        if (z <= 25) return site.at(x, 1, NORTH_Z);
        if (x >= 28 && x <= 30 && z <= 28) return site.at(WALK_X, 1, z);
        if (x >= 28 || x <= 20) return site.at(x, 1, SOUTH_Z);
        return site.at(WALK_X, 1, Mth.clamp(z, NORTH_Z, SOUTH_Z));
    }

    /** 0 the north road band, 1 the south road band, 2 the gate muster area, -1 anywhere else (template-local). */
    private static int band(BlockPos p) {
        int x = p.getX(), z = p.getZ();
        if (z <= 20) return 0;
        if (z >= 31 && z <= 37) return 1;
        if (z >= 38 && z <= 44 && x >= 21 && x <= 27) return 2;
        return -1;
    }

    private static boolean walkway(BlockPos p) {
        int x = p.getX(), z = p.getZ();
        // From z 13, so a guard who stops a block short of the north junction still counts as on the walkway.
        return Math.abs(x - WALK_X) <= 1 && z >= 13 && z <= 37 || x >= 21 && x <= 27 && z >= 38 && z <= 44;
    }

    static BlockPos local(Site site, BlockPos world) {
        Rotation back = switch (site.rotation) {
            case CLOCKWISE_90 -> Rotation.COUNTERCLOCKWISE_90;
            case COUNTERCLOCKWISE_90 -> Rotation.CLOCKWISE_90;
            default -> site.rotation;
        };
        return world.subtract(site.origin).rotate(back);
    }
}
