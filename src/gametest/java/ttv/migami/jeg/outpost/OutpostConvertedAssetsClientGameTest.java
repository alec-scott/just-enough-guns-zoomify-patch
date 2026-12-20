package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.data.subdata.VehicleWeaponInfo;
import ttv.migami.jeg.vehicle.entity.AutoDefenceEntity;
import ttv.migami.jeg.vehicle.entity.FlakCannonEntity;
import ttv.migami.jeg.vehicle.entity.SentryEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.util.VehicleWeaponStats;

public final class OutpostConvertedAssetsClientGameTest implements FabricClientGameTest {
    private static final BlockPos ORIGIN = new BlockPos(1600, 20, 1600);
    private static final BlockPos ROAD = ORIGIN.offset(224, 0, 24);
    private static final BlockPos AIR_ORIGIN = ROAD.offset(128, 0, 128);
    private static final BlockPos HOVER = AIR_ORIGIN.offset(14, 9, 20);
    private static final BlockPos PROOF = AIR_ORIGIN.offset(256, 0, 0);
    private static final String CAPTURE = "pickup_west";
    private static final String WRECK = "yx100";
    private static final String REMOVAL = "pickup_east";
    private static final String CONTROL = "sentry";
    private static final String TAG = "jeg_outpost_vehicle";

    @Override
    public void runTest(ClientGameTestContext context) {
        TestWorldSave save;
        Map<String, UUID> initial;
        long originalDeadline;
        long deadline;
        try (var world = context.worldBuilder().create()) {
            save = world.getWorldSave();
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty normal");
            server.runCommand("gamerule spawn_mobs true");
            server.runOnServer(s -> {
                s.getPlayerList().setViewDistance(3);
                s.getPlayerList().setSimulationDistance(3);
                forceYard(s.overworld(), true);
            });
            waitFor(context, () -> server.computeOnServer(s -> yardEntitiesLoaded(s.overworld())), "yard entities did not load");
            initial = server.computeOnServer(s -> prepare(s.overworld()));
            waitFor(context, () -> server.computeOnServer(s -> {
                var level = s.overworld();
                return absentProof(level, site(level)) != null && level.getEntity(initial.get(CONTROL)) == null;
            }), "converted chunks and control asset did not unload");
            Vec3 start = server.computeOnServer(s -> {
                var level = s.overworld();
                var site = site(level);
                check(site.lostAssets.isEmpty(), "chunk unload counted as loss");
                check(!OutpostSites.get(level).loaded.contains(site), "unloaded site active");
                var pickup = vehicle(level, initial.get(CAPTURE));
                var player = level.players().getFirst();
                check(player.startRiding(pickup, true, true), "brief mount");
                player.stopRiding();
                check(site.lostAssets.isEmpty() && pickup.entityTags().contains(TAG), "brief mount transferred vehicle");
                check(player.startRiding(pickup, true, true), "board for drive");
                return pickup.position();
            });
            context.waitTicks(10);
            context.getInput().holdKey(options -> options.keyUp);
            try {
                waitFor(context, () -> server.computeOnServer(s ->
                        vehicle(s.overworld(), initial.get(CAPTURE)).position().distanceTo(start) >= 5), "pickup did not drive");
            } finally {
                context.getInput().releaseKey(options -> options.keyUp);
            }
            originalDeadline = server.computeOnServer(s -> {
                var level = s.overworld();
                var site = site(level);
                var pickup = vehicle(level, initial.get(CAPTURE));
                level.players().getFirst().stopRiding();
                var wreck = vehicle(level, initial.get(WRECK));
                wreck.hurtServer(level, level.damageSources().generic(), 1000000F);
                check(wreck.isWrecked(), "damage did not wreck vehicle");
                return site.replaceAfter;
            });
            context.waitTicks(10);
            deadline = server.computeOnServer(s -> {
                var level = s.overworld();
                var site = site(level);
                var pickup = vehicle(level, initial.get(CAPTURE));
                var survivor = vehicle(level, initial.get(REMOVAL));
                float health = survivor.vehicleHealth();
                check(OutpostUpgrade.proofHold(level, site).code() == OutpostUpgrade.Code.UNLOADED
                        && site.replaceAfter == originalDeadline && site.lostAssets.size() == 2, "pending loss before contact");
                survivor.hurtServer(level, level.damageSources().generic(), 10F);
                check(survivor.vehicleHealth() < health && !survivor.isWrecked() && survivor.isAlive()
                        && survivor.entityTags().contains(TAG) && site.lostAssets.size() == 2
                        && site.replaceAfter > originalDeadline && site.replaceAfter == level.getGameTime() + OutpostReplacements.QUIET,
                        "nonlethal contact did not extend quiet period");
                LoggerFactory.getLogger("jeg-gametest").info("CONVERTED CONTACT hp={} to {} deadline={} to {}",
                        health, survivor.vehicleHealth(), originalDeadline, site.replaceAfter);
                survivor.discard();
                String hold = OutpostUpgrade.hold(level, site);
                check(absentProof(level, site) != null && hold != null, "site revalidated during events");
                LoggerFactory.getLogger("jeg-gametest").info(
                        "CONVERTED ASSETS hold={} missing={} staffed={} slots={} events={} tag={} drive={}",
                        hold, absentProof(level, site), site.staffed, initial, site.lostAssets,
                        pickup.entityTags().contains(TAG), pickup.position().distanceTo(start));
                check(events(initial).equals(site.lostAssets) && !pickup.entityTags().contains(TAG), "missing loss or capture");
                check(site.replaceAfter == level.getGameTime() + OutpostReplacements.QUIET, "loss deadline");
                OutpostRepair.get(level).service(level, site, site.replaceAfter);
                check(site.assets.equals(initial), "replacement while unloaded");
                logRegistry(level, site, "before-save");
                return site.replaceAfter;
            });
        }

        try (var world = save.open()) {
            var server = world.getServer();
            server.runOnServer(s -> {
                logRegistry(s.overworld(), site(s.overworld()), "opened");
                forceYard(s.overworld(), true);
            });
            waitFor(context, () -> server.computeOnServer(s -> {
                var level = s.overworld();
                return OutpostSites.get(level).loaded.contains(site(level))
                        && level.getEntity(initial.get(CAPTURE)) != null && level.getEntity(initial.get(CONTROL)) != null
                        && level.isPositionEntityTicking(site(level).at(6, 1, 40));
            }), "converted assets did not reload");
            server.runOnServer(s -> verifyReload(s.overworld(), initial, originalDeadline, deadline));
            var aircraft = server.computeOnServer(s -> readyGuns(s.overworld()));
            waitFor(context, () -> server.computeOnServer(s -> {
                var level = s.overworld();
                return flak(level).orderedTarget() == vehicle(level, aircraft);
            }), "current Airfield flak did not acquire beyond staffing range");
            server.runOnServer(s -> {
                var level = s.overworld();
                var site = airfield(level);
                var target = vehicle(level, aircraft);
                check(!site.center.closerThan(target.blockPosition(), 112), "flak order inside staffing range");
                var player = level.players().getFirst();
                player.stopRiding();
                target.snapTo(HOVER, 0, 0);
                player.teleportTo(target.getX(), target.getY(), target.getZ());
                target.rememberSeatAssignment(player, 1);
                check(player.startRiding(target, true, true), "board near AH-6");
                target.setDeltaMovement(Vec3.ZERO);
                target.setInvulnerable(true);
                player.setInvulnerable(true);
            });
            acquire(context, server, aircraft);
            var proof = ChunkPos.containing(PROOF);
            server.runOnServer(s -> s.overworld().setChunkForced(proof.x(), proof.z(), false));
            for (int tick = 0; tick < 600; tick++) {
                if (server.computeOnServer(s -> proof.equals(absentProof(s.overworld(), airfield(s.overworld()))))) break;
                hover(context, server, aircraft, 1);
            }
            verifyHold(context, server, aircraft, OutpostUpgrade.Code.UNLOADED);
            server.runOnServer(s -> {
                s.overworld().setChunkForced(proof.x(), proof.z(), true);
                s.overworld().getChunk(proof.x(), proof.z());
            });
            acquire(context, server, aircraft);
            server.runOnServer(s -> airfield(s.overworld()).conversion += "-conflict");
            verifyHold(context, server, aircraft, OutpostUpgrade.Code.ERROR);
            server.runOnServer(s -> {
                var site = airfield(s.overworld());
                site.conversion = site.conversion.replace("-conflict", "");
            });
            acquire(context, server, aircraft);
            server.runOnServer(s -> {
                var level = s.overworld();
                var site = airfield(level);
                var target = vehicle(level, aircraft);
                var sentry = sentry(level);
                var player = level.players().getFirst();
                check(sentry.orderedTarget() == target && flak(level).orderedTarget() == target
                        && OutpostVehicles.visible(level, site, sentry, player, 64)
                        && !OutpostRepair.get(level).defeated(site), "inactive capture fixture");
                verifyDefenceRoundDamage(level, sentry, target, 8.0F, 4.0F);
                verifyDefenceRoundDamage(level, flak(level), target, 6.0F, 3.0F);
                LoggerFactory.getLogger("jeg-gametest").info("CONVERTED BURST reacquired sentry and flak target={} rounds={} distance={}",
                        target.getUUID(), OutpostVehicles.SENTRY_BURST_ROUNDS, sentry.distanceTo(target));
                player.stopRiding();
                player.setGameMode(GameType.CREATIVE);
                check(player.startRiding(sentry, true, true), "board sentry");
                check(sentry.orderedTarget() == null, "captured sentry inherited burst against " + target.getUUID()
                        + " owned=" + sentry.outpostOwned() + " capture=" + site.lostAssets.get(sentry.getUUID()));
                player.stopRiding();
                var gun = flak(level);
                check(player.startRiding(gun, true, true) && gun.orderedTarget() == null, "board flak");
                player.stopRiding();
                check(!gun.outpostOwned() && !sentry.outpostOwned()
                        && Boolean.TRUE.equals(site.lostAssets.get(gun.getUUID()))
                        && Boolean.TRUE.equals(site.lostAssets.get(sentry.getUUID())), "roof gun capture");
                site.conversion += "-conflict";
                for (int tick = 0; tick < OutpostVehicles.SENTRY_BURST_INTERVAL; tick++) {
                    sentry.tick();
                    check(sentry.orderedTarget() == null && !sentry.isWeaponFiring(), "inherited burst after dismount");
                }
            });
            playerFire(context, server, CONTROL, 8.0F);
            playerFire(context, server, "flak_west", 6.0F);
        }
    }

    private static void hover(ClientGameTestContext context, TestServerContext server, UUID aircraft, int ticks) {
        int id = server.computeOnServer(s -> vehicle(s.overworld(), aircraft).getId());
        for (int tick = 0; tick < ticks; tick++) {
            context.runOnClient(mc -> {
                if (mc.level.getEntity(id) instanceof VehicleEntity heli) holdPosition(heli);
            });
            server.runOnServer(s -> holdPosition(vehicle(s.overworld(), aircraft)));
            context.waitTick();
        }
    }

    private static void holdPosition(VehicleEntity heli) {
        heli.setPos(Vec3.atBottomCenterOf(HOVER));
        heli.setDeltaMovement(Vec3.ZERO);
        heli.setOnGround(false);
    }

    private static void acquire(ClientGameTestContext context, TestServerContext server, UUID aircraft) {
        hover(context, server, aircraft, OutpostVehicles.SENTRY_BURST_INTERVAL + Outposts.SCAN_INTERVAL);
        server.runOnServer(s -> {
            var level = s.overworld();
            var site = airfield(level);
            var target = vehicle(level, aircraft);
            var player = level.players().getFirst();
            var sentry = sentry(level);
            var gun = flak(level);
            check(sentry.orderedTarget() == target && gun.orderedTarget() == target,
                    "active acquisition sentry=" + sentry.orderedTarget() + " flak=" + gun.orderedTarget()
                    + " loaded=" + OutpostSites.get(level).loaded.contains(site) + " difficulty=" + level.getDifficulty()
                    + " target=" + target + " rider=" + player + " sentry=" + sentry
                    + " visible=" + OutpostVehicles.visible(level, site, sentry, player, 64)
                    + " hostile=" + OutpostVehicles.hostileAircraft(level, gun, target) + " sight=" + gun.canSee(target));
        });
    }

    private static void verifyHold(ClientGameTestContext context, TestServerContext server, UUID aircraft, OutpostUpgrade.Code code) {
        server.runOnServer(s -> {
            var level = s.overworld();
            var target = vehicle(level, aircraft);
            check(OutpostUpgrade.proofHold(level, airfield(level)).code() == code, "wrong proof hold");
            for (var gun : List.of(sentry(level), flak(level))) {
                gun.orderTarget(target, 100, OutpostVehicles.SENTRY_BURST_ROUNDS);
                gun.tick();
                check(gun.orderedTarget() == null, "held gun kept a stale order " + code);
            }
        });
        for (int i = 0; i < 3; i++) {
            hover(context, server, aircraft, Outposts.SCAN_INTERVAL);
            server.runOnServer(s -> {
                var level = s.overworld();
                var site = airfield(level);
                var target = vehicle(level, aircraft);
                var gun = flak(level);
                check(OutpostUpgrade.proofHold(level, site).code() == code && gun.orderedTarget() == null
                        && sentry(level).orderedTarget() == null && OutpostVehicles.hostileAircraft(level, gun, target)
                        && gun.canSee(target) && OutpostVehicles.visible(level, site, sentry(level), level.players().getFirst(), 64),
                        "held " + code + " flak=" + gun.orderedTarget() + " sentry=" + sentry(level).orderedTarget()
                        + " hostile=" + OutpostVehicles.hostileAircraft(level, gun, target) + " aircraft=" + target
                        + " sight=" + gun.canSee(target) + " player=" + level.players().getFirst()
                        + " visible=" + OutpostVehicles.visible(level, site, sentry(level), level.players().getFirst(), 64));
            });
        }
        LoggerFactory.getLogger("jeg-gametest").info("CONVERTED GUNS active then suppressed {}", code);
    }

    private static void verifyDefenceRoundDamage(ServerLevel level, AutoDefenceEntity gun, Entity target,
                                                 float normalDamage, float orderedDamage) {
        var weapon = gun.vehicleData().defaults().weapons().getFirst();
        var stats = VehicleWeaponStats.get(weapon.weaponId());
        try {
            var configure = AutoDefenceEntity.class.getDeclaredMethod("configureVehicleRound", BulletEntity.class,
                    VehicleWeaponInfo.class);
            var orderingRound = AutoDefenceEntity.class.getDeclaredField("orderingRound");
            configure.setAccessible(true);
            orderingRound.setAccessible(true);
            check(orderingRound.get(gun) == null, "order state leaked outside shot creation");

            var autonomous = new BulletEntity(level, gun, stats, Vec3.ZERO, stats.damage());
            configure.invoke(gun, autonomous, weapon);
            check(roundDamage(level, autonomous) == normalDamage, gun + " autonomous round damage");

            var ordered = new BulletEntity(level, gun, stats, Vec3.ZERO, stats.damage());
            orderingRound.set(gun, target);
            try {
                configure.invoke(gun, ordered, weapon);
            } finally {
                orderingRound.set(gun, null);
            }
            check(ordered.getOwner() == gun && roundDamage(level, ordered) == orderedDamage, gun + " ordered round damage");
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("defence shot configuration", e);
        }
    }

    private static float roundDamage(ServerLevel level, BulletEntity bullet) {
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        bullet.saveWithoutId(output);
        return output.buildResult().getFloatOr("Damage", -1.0F);
    }

    private static void playerFire(ClientGameTestContext context, TestServerContext server, String slot, float damage) {
        server.runOnServer(s -> {
            var level = s.overworld();
            var gun = vehicle(level, airfield(level).assets.get(slot));
            gun.addAmmoForAi(gun.vehicleData().defaults().weapons().getFirst().ammoId(), 100);
            gun.reloadAiVehicleWeapons();
            var player = level.players().getFirst();
            player.teleportTo(gun.getX(), gun.getY(), gun.getZ());
            check(player.startRiding(gun, true, true), "remount " + slot);
        });
        context.waitTicks(10);
        context.getInput().holdKey(options -> options.keyAttack);
        try {
            waitFor(context, () -> server.computeOnServer(s -> {
                var level = s.overworld();
                var gun = vehicle(level, airfield(level).assets.get(slot));
                var player = level.players().getFirst();
                return player.getVehicle() == gun && gun.isWeaponFiring()
                        && !level.getEntitiesOfClass(BulletEntity.class, gun.getBoundingBox().inflate(128),
                                b -> b.getOwner() == player && roundDamage(level, b) == damage).isEmpty();
            }), "no player fire " + slot);
        } finally {
            context.getInput().releaseKey(options -> options.keyAttack);
        }
        server.runOnServer(s -> s.overworld().players().getFirst().stopRiding());
        LoggerFactory.getLogger("jeg-gametest").info("CONVERTED PLAYER FIRE {}", slot);
    }

    private static Map<String, UUID> prepare(ServerLevel level) {
        var sites = OutpostSites.get(level);
        var site = sites.register(level, ORIGIN, Rotation.NONE, 1, false);
        var template = level.getStructureManager().get(Reference.id("outpost/upgrade/yard_field")).orElseThrow();
        check(template.placeInWorld(level, ORIGIN, ORIGIN, new StructurePlaceSettings().setIgnoreEntities(true),
                level.getRandom(), Block.UPDATE_CLIENTS), "legacy template");
        var converted = OutpostUpgrade.inspect(level, new OutpostUpgrade.Candidate(site, null, null), true);
        check(converted.startsWith("Upgraded") && !site.convertedChunks.isEmpty()
                && OutpostUpgrade.hold(level, site) == null, converted);
        site.decorPending = false;
        site.staffed = site.expandedRoster = true;
        OutpostReinforcements.checkRoster(level, site);
        OutpostVehicles.tick(level, site, false);
        var initial = Map.copyOf(site.assets);
        check(initial.keySet().equals(Set.of(CAPTURE, WRECK, REMOVAL, CONTROL)), "fleet " + initial);
        for (var p : BlockPos.betweenClosed(ROAD.offset(-10, 0, -6), ROAD.offset(14, 0, 30))) {
            level.setBlock(p, Blocks.SMOOTH_STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        vehicle(level, initial.get(CAPTURE)).snapTo(ROAD.above(), 0, 0);
        vehicle(level, initial.get(WRECK)).snapTo(ROAD.offset(9, 1, 0), 0, 0);
        vehicle(level, initial.get(REMOVAL)).snapTo(ROAD.offset(-8, 1, 0), 0, 0);
        level.players().getFirst().teleportTo(ROAD.getX() + .5, ROAD.getY() + 1, ROAD.getZ() - 4.5);
        forceYard(level, false);
        return initial;
    }

    private static void logRegistry(ServerLevel level, Site site, String phase) {
        LoggerFactory.getLogger("jeg-gametest").info(
                "CONVERTED REGISTRY {} time={} quiet={} events={} slots={} staffed={} expanded={} checked={} homes={} vacancies={}",
                phase, level.getGameTime(), site.replaceAfter, site.lostAssets, site.assets, site.staffed,
                site.expandedRoster, site.rosterChecked, site.homes.size(), site.vacancies.size());
    }

    private static void verifyReload(ServerLevel level, Map<String, UUID> initial, long originalDeadline, long deadline) {
        var site = site(level);
        var repair = OutpostRepair.get(level);
        logRegistry(level, site, "loaded");
        OutpostReinforcements.checkRoster(level, site);
        logRegistry(level, site, "checked");
        check(site.lostAssets.equals(events(initial)), "reload losses " + site.lostAssets + " expected " + events(initial));
        check(site.assets.equals(initial), "reload slots " + site.assets + " expected " + initial);
        check(site.replaceAfter == deadline, "reload deadline " + site.replaceAfter + " expected " + deadline);
        var pickup = vehicle(level, initial.get(CAPTURE));
        check(!pickup.entityTags().contains(TAG) && !pickup.isWrecked(), "player vehicle changed after reload");
        var pickupType = pickup.getType();
        var pad = site.at(6, 1, 40);
        pickup.snapTo(pad, 180, 0);
        var conversion = site.conversion;
        site.conversion = conversion + "-conflict";
        var convertedChunks = site.convertedChunks;
        var mixed = new ArrayList<>(convertedChunks);
        mixed.addFirst(ChunkPos.pack(-200, -200));
        site.convertedChunks = List.copyOf(mixed);
        check(OutpostUpgrade.proofHold(level, site).code() == OutpostUpgrade.Code.ERROR
                && !OutpostSites.get(level).loaded.contains(site), "proof conflict active");
        OutpostReplacements.lost(vehicle(level, initial.get(CONTROL)), false);
        repair.service(level, site, deadline);
        check(site.assets.equals(initial) && site.lostAssets.equals(events(initial)), "proof conflict replayed events");
        site.conversion = conversion;
        site.convertedChunks = convertedChunks;
        check(OutpostUpgrade.hold(level, site) == null, "proof did not revalidate");
        repair.service(level, site, originalDeadline);
        check(site.assets.equals(initial) && site.lostAssets.equals(events(initial)), "replaced at original deadline");
        repair.service(level, site, deadline - 1);
        check(site.assets.equals(initial), "replaced before quiet deadline");
        repair.service(level, site, deadline);
        check(site.assets.get(CAPTURE).equals(initial.get(CAPTURE)) && pickup.isAlive(), "occupied pad replaced");
        var wreckReplacement = site.assets.get(WRECK);
        check(!wreckReplacement.equals(initial.get(WRECK)) && !site.assets.get(REMOVAL).equals(initial.get(REMOVAL)),
                "unoccupied slots not replaced at extended deadline");
        pickup.snapTo(ROAD.offset(0, 1, 15), 0, 0);
        repair.service(level, site, deadline + 20);
        var stable = Map.copyOf(site.assets);
        check(stable.get(WRECK).equals(wreckReplacement), "wreck replaced twice");
        for (String changed : new String[]{CAPTURE, WRECK, REMOVAL}) {
            var fresh = vehicle(level, stable.get(changed));
            check(!stable.get(changed).equals(initial.get(changed)) && fresh.entityTags().contains(TAG)
                    && level.getEntitiesOfClass(VehicleEntity.class, fresh.getBoundingBox(),
                    entity -> entity.isAlive() && entity.getType() == fresh.getType()).size() == 1,
                    "replacement count " + changed);
        }
        var replacement = vehicle(level, stable.get(CAPTURE));
        repair.service(level, site, deadline + 100);
        check(replacement.getType() == pickupType && stable.equals(site.assets) && site.lostAssets.isEmpty()
                && stable.get(CONTROL).equals(initial.get(CONTROL)) && pickup.isAlive()
                && !pickup.entityTags().contains(TAG), "replacement count or player protection");
        LoggerFactory.getLogger("jeg-gametest").info("CONVERTED ASSETS reloaded and replaced: original={} current={} deadline={}",
                initial, stable, deadline);
    }

    private static UUID readyGuns(ServerLevel level) {
        var sites = OutpostSites.get(level);
        var site = sites.register(level, AIR_ORIGIN, Rotation.NONE, Outposts.AIRFIELD, true);
        site.staffed = site.expandedRoster = true;
        site.decorPending = false;
        var pad = site.at(-12, 12, 2);
        var sentryPad = site.at(29, 1, 29);
        var flight = pad.offset(0, 118, -12);
        for (var pos : List.of(pad, sentryPad, flight, site.center, PROOF, HOVER)) {
            var chunk = ChunkPos.containing(pos);
            level.setChunkForced(chunk.x(), chunk.z(), true);
            level.getChunk(chunk.x(), chunk.z());
        }
        var changes = new ListTag();
        for (var pos : List.of(pad, site.center, PROOF)) {
            var change = new CompoundTag();
            change.putLong("pos", pos.asLong());
            changes.add(change);
        }
        var proof = new CompoundTag();
        proof.put("changes", changes);
        proof.putString("beforeHash", "gun-fixture-before");
        proof.putString("afterHash", "gun-fixture-after");
        OutpostUpgrade.certify(level, site, proof);
        for (int x = 22; x <= 26; x++) {
            for (int z = 5; z <= 9; z++) {
                var floor = (x == 24 && z == 8 ? Blocks.OCHRE_FROGLIGHT : Blocks.SMOOTH_STONE);
                level.setBlock(site.at(x, 10, z), floor.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
        level.setBlock(pad.below(), Blocks.SMOOTH_STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(sentryPad.below(), Blocks.SMOOTH_STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        var flak = ModEntities.FLAK.get().create(level, EntitySpawnReason.STRUCTURE);
        var sentry = ModEntities.SENTRY.get().create(level, EntitySpawnReason.STRUCTURE);
        flak.snapTo(pad, 180, 0);
        sentry.snapTo(sentryPad, 180, 0);
        flak.addTag(FlakCannonEntity.OUTPOST_TAG);
        sentry.addTag(SentryEntity.OUTPOST_TAG);
        check(level.addFreshEntity(flak) && level.addFreshEntity(sentry), "gun fixture spawn");
        sites.deployed(site, "flak_west", flak.getUUID());
        sites.deployed(site, CONTROL, sentry.getUUID());
        var helicopter = ModEntities.AH6.get().create(level, EntitySpawnReason.COMMAND);
        helicopter.snapTo(flight, 0, 0);
        helicopter.setNoGravity(true);
        check(level.addFreshEntity(helicopter), "airborne target spawn");
        var player = level.players().getFirst();
        player.teleportTo(flight.getX() + .5, flight.getY(), flight.getZ() + .5);
        player.setGameMode(GameType.SURVIVAL);
        check(player.startRiding(helicopter, true, true), "airborne target board");
        return helicopter.getUUID();
    }

    private static Site airfield(ServerLevel level) {
        return OutpostSites.get(level).all.get(AIR_ORIGIN);
    }

    private static FlakCannonEntity flak(ServerLevel level) {
        return (FlakCannonEntity) vehicle(level, airfield(level).assets.get("flak_west"));
    }

    private static SentryEntity sentry(ServerLevel level) {
        return (SentryEntity) vehicle(level, airfield(level).assets.get(CONTROL));
    }

    private static Map<UUID, Boolean> events(Map<String, UUID> slots) {
        return Map.of(slots.get(CAPTURE), true, slots.get(WRECK), false, slots.get(REMOVAL), false);
    }

    private static Site site(ServerLevel level) {
        return OutpostSites.get(level).all.get(ORIGIN);
    }

    private static ChunkPos absentProof(ServerLevel level, Site site) {
        for (long key : site.convertedChunks) {
            var pos = ChunkPos.unpack(key);
            if (level.getChunkSource().getChunkNow(pos.x(), pos.z()) == null) return pos;
        }
        return null;
    }

    private static VehicleEntity vehicle(ServerLevel level, UUID id) {
        check(level.getEntity(id) instanceof VehicleEntity, "missing vehicle " + id);
        return (VehicleEntity) level.getEntity(id);
    }

    private static void forceYard(ServerLevel level, boolean force) {
        var chunk = ChunkPos.containing(ORIGIN.offset(24, 0, 24));
        for (int x = chunk.x() - 4; x <= chunk.x() + 4; x++) {
            for (int z = chunk.z() - 4; z <= chunk.z() + 4; z++) {
                level.setChunkForced(x, z, force);
                if (force) level.getChunk(x, z);
            }
        }
    }

    private static boolean yardEntitiesLoaded(ServerLevel level) {
        var chunk = ChunkPos.containing(ORIGIN);
        for (int x = chunk.x() - 1; x <= chunk.x() + 3; x++) {
            for (int z = chunk.z() - 1; z <= chunk.z() + 3; z++) {
                if (!level.areEntitiesLoaded(ChunkPos.pack(x, z))) return false;
            }
        }
        return true;
    }

    private static void waitFor(ClientGameTestContext context, BooleanSupplier condition, String label) {
        for (int tick = 0; tick < 600; tick += 5) {
            if (condition.getAsBoolean()) return;
            context.waitTicks(5);
        }
        throw new AssertionError(label);
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }
}
