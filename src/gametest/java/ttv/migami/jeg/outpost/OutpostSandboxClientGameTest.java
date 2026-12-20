package ttv.migami.jeg.outpost;

import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.DataPackConfig;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.CampfireBlockEntity;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.phys.AABB;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.entity.ai.GunAttackGoal;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.item.GunItem;
import ttv.migami.jeg.mixin.MobAccessor;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.SentryEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/** Explicit -PgameTests=OutpostSandbox only. Two fresh normal worlds. */
public final class OutpostSandboxClientGameTest implements FabricClientGameTest {
    private static final String PACK = "jeg:outposts";
    private static final String SEED = "481924";

    private static final ChunkPos VANILLA = new ChunkPos(-51, 2);
    private static final ChunkPos SNOW = new ChunkPos(-78, -29);

    @Override
    public void runTest(ClientGameTestContext context) {
        // A dedicated start reloads worldgen registries from the saved pack selection.
        try (var server = context.worldBuilder().setUseConsistentSettings(false).adjustSettings(ui -> {
            ui.setSeed(SEED);
            var c = ui.getSettings();
            var config = c.dataConfiguration();
            var packs = config.dataPacks();
            var on = new ArrayList<>(packs.getEnabled());
            var off = new ArrayList<>(packs.getDisabled());
            on.remove(PACK);
            if (!off.contains(PACK)) off.add(PACK);
            ui.setSettings(new WorldCreationContext(c.options(), c.datapackDimensions(), c.selectedDimensions(),
                    c.worldgenRegistries(), c.dataPackResources(),
                    new WorldDataConfiguration(new DataPackConfig(on, off), config.enabledFeatures()), c.initialWorldCreationOptions()));
        }).createServer(properties())) {
            server.runOnServer(s -> {
                ServerLevel level = s.overworld();
                check(s.getPackRepository().getAvailableIds().contains(PACK), "Pack not registered");
                check(!Outposts.enabled(level), "Explicit opt-out ignored");
                checkVanilla(level, false);
                check(OutpostSites.get(level).all.isEmpty(), "Vanilla start registered");
                LoggerFactory.getLogger("jeg-gametest").info("OUTPOST opt-out vanilla control passed");
            });
        }

        try (var server = context.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(ui -> ui.setSeed(SEED)).createServer(properties());
             var world = server.connect()) {
            world.getClientLevel().waitForChunksRender();
            exercise(context, server);
        }
    }

    private static Properties properties() {
        Properties props = new Properties();
        // Other lanes may already be using Minecraft's default port.
        props.setProperty("server-ip", "127.0.0.1");
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            props.setProperty("server-port", Integer.toString(socket.getLocalPort()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        props.setProperty("level-name", "outpost-test-" + UUID.randomUUID());
        props.setProperty("level-seed", SEED);
        props.setProperty("level-type", "minecraft:normal");
        props.setProperty("view-distance", "5");
        props.setProperty("simulation-distance", "5");
        props.setProperty("difficulty", "normal");
        return props;
    }

    private static void exercise(ClientGameTestContext context, TestServerContext server) {
        checkLayouts(server);
        server.runCommand("difficulty normal");
        // Let the roster and fleet finish spawning before the player becomes a live target.
        server.runCommand("gamemode creative @a");
        server.runCommand("effect give @a minecraft:resistance 120 4 true");
        BlockPos origin = server.computeOnServer(s -> {
            ServerLevel level = s.overworld();
            check(Outposts.enabled(level), "Pack absent from fresh world defaults");
            checkVanilla(level, true);
            var snowyStart = level.getChunk(SNOW.x(), SNOW.z()).getStartForStructure(outpost(level).value());
            var piece = (PoolElementStructurePiece) snowyStart.getPieces().getFirst();
            check(checkNatural(level, snowyStart) == 3, "Snow gameplay fixture must be Highland");

            var site = OutpostSites.get(level).all.get(piece.getPosition());
            var box = piece.getBoundingBox();
            check(box.getXSpan() == 48 && box.getZSpan() == 48, "Wrong yard size");
            for (int x = box.minX() >> 4; x <= box.maxX() >> 4; x++)
                for (int z = box.minZ() >> 4; z <= box.maxZ() >> 4; z++) level.getChunk(x, z);
            check(level.getBlockState(site.lamp).is(Blocks.REDSTONE_LAMP), "Missing lamp");
            check(level.getBlockState(Outposts.bell(level, site)).is(Blocks.BELL), "Missing bell");
            var p = site.at(19, 1, 36);
            s.getPlayerList().getPlayers().getFirst().teleportTo(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
            return site.origin;
        });
        context.waitTicks(20);
        Map<String, UUID> ids = server.computeOnServer(s -> {
            var level = s.overworld();
            Site site = OutpostSites.get(level).all.get(origin);
            checkScenery(level, site, OutpostRegion.SNOW);
            checkRemoval(level, site);
            assets(level, site, Biomes.SNOWY_SLOPES, ModEntities.PICKUP_HMG.get(), ModEntities.PICKUP_TOW.get(),
                    ModEntities.YX100.get(), DyeColor.LIGHT_BLUE, DyeColor.BLUE);
            checkCodec(site);
            return Map.copyOf(site.assets);
        });
        record Alarm(long end, List<Pillager> roster) {}
        Alarm alarm = server.computeOnServer(s -> {
            var level = s.overworld();
            Site site = OutpostSites.get(level).all.get(origin);
            var player = s.getPlayerList().getPlayers().getFirst();
            player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
            check(!player.isCreative() && !player.isSpectator() && player.isAlive(), "Expected live survival player");
            var roster = guards(level, site);
            long snowyHomes = site.homes.values().stream()
                    .filter(home -> level.getBlockState(home).is(Blocks.SNOW)).count();
            LoggerFactory.getLogger("jeg-gametest").info("OUTPOST staffed={} snowy homes={} player={}",
                    roster.size(), snowyHomes, player.blockPosition());
            check(snowyHomes > 0, "Expected naturally snow-covered guard homes");
            OutpostGuards.staff(level, site);
            check(guards(level, site).containsAll(roster), "Repeat staffing changed the roster");
            check(site.alertUntil == 0, "Alert before hit");
            Pillager victim = roster.stream().min(java.util.Comparator.comparingDouble(player::distanceToSqr)).orElseThrow();
            check(player.distanceToSqr(victim) < 16, "Guard out of reach");
            LoggerFactory.getLogger("jeg-gametest").info("OUTPOST hit guard={} home={} health={} tick={}",
                    victim.getUUID(), site.homes.get(victim.getUUID()), victim.getHealth(), level.getGameTime());
            check(victim.hurtServer(level, player.damageSources().playerAttack(player), 1F), "Hit rejected");
            check(site.alertUntil == level.getGameTime() + 600 && site.readyAt == site.alertUntil + 1200, "Alert timing");
            // Move clear of the struck guard before the responding crew fires down the road.
            var gate = site.at(24, 1, 46);
            player.teleportTo(gate.getX() + .5, gate.getY(), gate.getZ() + .5);
            return new Alarm(site.alertUntil, List.copyOf(roster));
        });
        long end = alarm.end();
        // Compare visibility and targets on the same server scan, before moving guards
        // change sight lines or start yielding between scans.
        String response = "No guard scan observed";
        for (int sample = 0; sample < 65; sample++) {
            context.waitTicks(1);
            var scanned = server.computeOnServer(s -> {
                var level = s.overworld();
                return level.getGameTime() % Outposts.SCAN_INTERVAL == 0
                        ? checkResponse(level, origin, alarm.roster()) : null;
            });
            if (scanned == null) continue;
            response = scanned;
            if (response.isEmpty()) break;
        }
        check(response.isEmpty(), "Incomplete group response " + response);
        long previousAction = server.computeOnServer(s -> {
            var level = s.overworld();
            Site site = OutpostSites.get(level).all.get(origin);
            guards(level, site);
            var player = s.getPlayerList().getPlayers().getFirst();
            check(level.getBlockState(site.lamp).getValue(RedstoneLampBlock.LIT), "Lamp state off");
            check(!OutpostGuards.alert(level, site) && site.alertUntil == end, "Timer retriggered");
            check(ids.equals(site.assets), "Asset ownership changed");
            level.getEntity(ids.get("pickup_west")).discard();
            LoggerFactory.getLogger("jeg-gametest").info("OUTPOST survival hit, group response, lamp state and repeat lock passed at {}", site.center);
            // Stay on the visible gate approach. Moving to (29,32) puts the
            // sentry's target directly among guards yielding to the vehicles.
            var sentry = (SentryEntity) level.getEntity(ids.get("sentry"));
            long previous = sentry.getPersistentData().getLongOr("JegCampNextAction", 0L);
            LoggerFactory.getLogger("jeg-gametest").info("OUTPOST sentry before tick={} previousAction={} sight={}",
                    level.getGameTime(), previous, sentry.canSee(player));
            return previous;
        });
        // A burst can have started during the alert. Allow the next scan after its cooldown.
        waitForScan(context, server, previousAction);
        long survivalAction = server.computeOnServer(s -> {
            var level = s.overworld();
            Site site = OutpostSites.get(level).all.get(origin);
            check(ids.equals(site.assets) && level.getEntity(ids.get("pickup_west")) == null, "Lost asset replaced");
            check(vehicles(level, site) == 2, "Unexpected vehicle count after discard");
            var sentry = (SentryEntity) level.getEntity(ids.get("sentry"));
            long action = sentry.getPersistentData().getLongOr("JegCampNextAction", 0L);
            var player = level.players().getFirst();
            LoggerFactory.getLogger("jeg-gametest").info("OUTPOST sentry survival tick={} nextAction={} sight={}",
                    level.getGameTime(), action, sentry.canSee(player));
            check(player.isAlive() && !player.isCreative() && !player.isSpectator() && action > previousAction,
                    "Sentry did not respond to the Survival player");
            checkSentryRoster(level, site, alarm.roster(), "Survival");
            return action;
        });
        server.runCommand("gamemode creative @a");
        waitForScan(context, server, survivalAction);
        server.runOnServer(s -> {
            var level = s.overworld();
            var site = OutpostSites.get(level).all.get(origin);
            var player = s.getPlayerList().getPlayers().getFirst();
            var sentry = (SentryEntity) level.getEntity(ids.get("sentry"));
            checkSentryRoster(level, site, alarm.roster(), "Creative");
            check(player.isCreative() && guards(level, site).stream().noneMatch(g -> g.getTarget() == player),
                    "Creative player targeted");
            check(level.getGameTime() > survivalAction && sentry.getPersistentData()
                    .getLongOr("JegCampNextAction", 0L) == survivalAction, "Creative sentry exemption failed");
            LoggerFactory.getLogger("jeg-gametest").info("OUTPOST Survival sentry action, Creative exemption and asset ownership passed tick={} due={}",
                    level.getGameTime(), survivalAction);
        });
        checkBiomeFleets(server, origin);
        checkDemo(context, server, origin);
    }

    private static void waitForScan(ClientGameTestContext context, TestServerContext server, long nextAction) {
        long now = server.computeOnServer(s -> s.overworld().getGameTime());
        check(nextAction <= now + OutpostVehicles.SENTRY_BURST_INTERVAL, "Unexpected sentry cooldown");
        long through = Math.max(nextAction, now) + Outposts.SCAN_INTERVAL + 2;
        for (int i = 0; i < 20; i++) {
            context.waitTicks(5);
            if (server.computeOnServer(s -> s.overworld().getGameTime()) >= through) return;
        }
        throw new AssertionError("Server did not reach sentry scan tick " + through);
    }

    private static void checkSentryRoster(ServerLevel level, Site site, List<Pillager> original, String phase) {
        LoggerFactory.getLogger("jeg-gametest").info("OUTPOST sentry {} tick={} original guards={}", phase,
                level.getGameTime(), original.stream().map(g -> g.getUUID() + " hp=" + g.getHealth()
                        + " loaded=" + (level.getEntity(g.getUUID()) == g)).toList());
        checkRoster(level, site, original);
    }

    private static void checkRoster(ServerLevel level, Site site, List<Pillager> original) {
        check(original.size() == 8, "Expected eight original guards");
        for (var guard : original) {
            var id = guard.getUUID();
            if (level.getEntity(id) != guard || !guard.isAlive() || !site.homes.containsKey(id)) {
                var source = guard.getLastDamageSource();
                throw new AssertionError("Guard " + id + " home=" + site.homes.get(id) + " pos=" + guard.blockPosition()
                        + " health=" + guard.getHealth() + " dead=" + guard.isDeadOrDying() + " removal=" + guard.getRemovalReason()
                        + " loaded=" + level.hasChunkAt(guard.blockPosition()) + " resolved=" + level.getEntity(id)
                        + " damage=" + source + " direct=" + (source == null ? null : source.getDirectEntity())
                        + " owner=" + (source == null ? null : source.getEntity()));
            }
        }
    }

    private static String checkResponse(ServerLevel level, BlockPos origin, List<Pillager> original) {
        Site site = OutpostSites.get(level).all.get(origin);
        var player = level.players().getFirst();
        check(player.isAlive() && !player.isCreative() && !player.isSpectator(), "Survival player lost");
        checkRoster(level, site, original);
        var details = new ArrayList<String>();
        int defenders = 0, targeted = 0, drivers = 0;
        var yields = guardTimes(OutpostResponse.class, "YIELD_NAV");
        var recalls = guardTimes(OutpostPatrol.class, "HOMEWARD");
        for (var guard : original) {
            var id = guard.getUUID();
            long yieldAge = level.getGameTime() - yields.getOrDefault(guard, -100L);
            String role;
            if (OutpostResponse.assigned(guard)) {
                role = "assigned";
                if (guard.getVehicle() instanceof VehicleEntity ride && ride.getControllingPassenger() == guard
                        && site.assets.containsValue(ride.getUUID()) && OutpostResponse.reserved(guard, ride)) {
                    drivers++;
                    role = "driving " + ride.getType().getDescriptionId();
                }
            } else if (OutpostDrivers.assigned(site, guard)) {
                role = "drill";
            } else if (recalls.getOrDefault(guard, 0L) > level.getGameTime() && !guard.getNavigation().isDone()) {
                role = "recalling";
            } else if (!guard.hasLineOfSight(player)) {
                role = "obstructed";
            } else if (yieldAge >= 0 && yieldAge < 6 && !guard.getNavigation().isDone()) {
                role = "yielding age=" + yieldAge;
            } else {
                defenders++;
                if (guard.getTarget() == player) targeted++;
                role = "defending";
            }
            details.add(id + " " + role + " at " + OutpostGuards.local(site, guard.blockPosition()).toShortString()
                    + " target=" + guard.getTarget() + " nav=" + guard.getNavigation().getTargetPos()
                    + " sight=" + guard.hasLineOfSight(player) + " yieldAge=" + yieldAge);
        }
        String summary = "drivers=" + drivers + " targeted=" + targeted + "/" + defenders + " " + details;
        if (drivers == 0 || defenders == 0 || targeted != defenders) {
            LoggerFactory.getLogger("jeg-gametest").info("OUTPOST scan {} {}", level.getGameTime(), summary);
            return summary;
        }
        LoggerFactory.getLogger("jeg-gametest").info("OUTPOST group response {}", summary);
        return "";
    }

    // Calling clearTraffic here would move guards and change the result. Read the actual
    // navigation timestamps instead, including when a crew is still approaching its vehicle.
    @SuppressWarnings("unchecked")
    private static Map<Pillager, Long> guardTimes(Class<?> owner, String name) {
        try {
            var field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return (Map<Pillager, Long>) field.get(null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Cannot observe " + name, e);
        }
    }

    private static void checkScenery(ServerLevel level, Site site, OutpostRegion region) {
        check(!site.decorPending && OutpostRegion.of(level.getBiome(site.center)) == region,
                "Unfinished or wrong scenery at " + site.center);
        var landmark = switch (region) {
            case SNOW -> Blocks.CAMPFIRE;
            case DESERT -> Blocks.WATER_CAULDRON;
            case BADLANDS -> Blocks.RAIL;
            case SAVANNA -> Blocks.ACACIA_LOG;
            case TAIGA -> Blocks.GRINDSTONE;
            case CHERRY -> Blocks.CHERRY_LOG;
            case MEADOW -> Blocks.BEEHIVE;
            case MOUNTAIN -> Blocks.LADDER;
            case FOREST -> Blocks.POTTED_FERN;
            case JUNGLE -> Blocks.BAMBOO_MOSAIC;
            case PLAINS -> Blocks.PUMPKIN;
            case OTHER -> Blocks.SMITHING_TABLE;
        };
        int landmarks = 0;
        int lanterns = 0;
        for (var cell : OutpostDecor.plan(region, site.variant)) {
            var pos = site.at(cell.x(), cell.y(), cell.z());
            var state = level.getBlockState(pos);
            var expected = cell.state().rotate(site.rotation);
            check(state.is(expected.getBlock()) && state.canSurvive(level, pos),
                    region + " " + site.variant + " at " + pos + " expected " + expected + " got " + state);
            if (state.is(landmark)) landmarks++;
            if (state.is(Blocks.LANTERN)) lanterns++;
            if (state.is(Blocks.CAMPFIRE) && region == OutpostRegion.SNOW) {
                check(state == expected && state.getValue(CampfireBlock.LIT) && level.canSeeSky(pos.above())
                        && level.getBlockEntity(pos) instanceof CampfireBlockEntity, "Invalid snow fire " + pos);
            }
        }
        check(region == OutpostRegion.SNOW ? landmarks == 3 && lanterns == 9 : landmarks > 0 && lanterns > 0,
                "Missing landmarks or lanterns for " + region);
        check(level.getBlockState(site.lamp).is(Blocks.REDSTONE_LAMP)
                && level.getBlockState(Outposts.bell(level, site)).is(Blocks.BELL), "Gate changed");
        LoggerFactory.getLogger("jeg-gametest").info("OUTPOST decor {} {} {} landmarks={} lanterns={}",
                region, site.variant, site.rotation, landmarks, lanterns);
    }

    private static void checkRemoval(ServerLevel level, Site site) {
        var lamp = OutpostDecor.plan(OutpostRegion.SNOW, site.variant).stream()
                .filter(c -> c.state().is(Blocks.LANTERN)).findFirst().orElseThrow();
        var pos = site.at(lamp.x(), lamp.y(), lamp.z());
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        var saved = Site.CODEC.encodeStart(JsonOps.INSTANCE, site).getOrThrow();
        var restored = Site.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow();
        OutpostScenery.install(level, restored);
        check(level.getBlockState(pos).isAir(), "Removed lantern regrew after reload");
        LoggerFactory.getLogger("jeg-gametest").info("OUTPOST lantern removal survived site codec round trip at {}", pos);
    }

    private static void checkDemo(ClientGameTestContext context, TestServerContext server, BlockPos natural) {
        server.runCommand("difficulty peaceful");
        var origin = server.computeOnServer(s -> {
            var level = s.overworld();
            var center = OutpostSites.get(level).all.get(natural).center;
            var base = new BlockPos(center.getX() - 24, 220, center.getZ() - 24);
            for (var pos : BlockPos.betweenClosed(base, base.offset(47, 0, 47))) {
                level.setBlock(pos, Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
            var feet = base.offset(24, 1, 64);
            level.setBlock(feet.below(), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
            var player = s.getPlayerList().getPlayers().getFirst();
            player.teleportTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
            player.setOnGround(true);
            return base;
        });
        context.waitTicks(10);
        int x = origin.getX() + 24;
        int z = origin.getZ() + 24;
        String fill = "fillbiome " + (x - 4) + " 216 " + (z - 4) + " " + (x + 4) + " 228 " + (z + 4) + " ";
        server.runCommand(fill + "minecraft:snowy_plains");
        server.runCommand("execute as @p at @s run jeg outpost demo field");
        server.runOnServer(s -> {
            var level = s.overworld();
            var demo = OutpostSites.get(level).all.get(origin);
            check(demo != null && !demo.staffed, "Peaceful demo failed");
            checkScenery(level, demo, OutpostRegion.SNOW);
            clearPlan(level, demo, OutpostRegion.SNOW);
        });
        List<String> failures = new ArrayList<>();
        for (int variant = 1; variant <= 3; variant++) {
            var site = new Site(origin, Rotation.NONE, Map.of(), false, 0, 0, variant, Map.of());
            if (variant > 1) server.runOnServer(s -> {
                var level = s.overworld();
                var id = Reference.id("outpost/yard_" + Outposts.variantName(site.variant));
                var template = level.getStructureManager().get(id).orElseThrow();
                check(template.placeInWorld(level, origin, origin, new StructurePlaceSettings().setIgnoreEntities(true),
                        level.getRandom(), Block.UPDATE_CLIENTS), "Failed to stage " + id);
            });
            for (var test : REGIONS.entrySet()) {
                server.runCommand(fill + test.getValue().identifier());
                server.runOnServer(s -> {
                    var level = s.overworld();
                    var region = test.getKey();
                    for (var cell : OutpostDecor.plan(region, site.variant)) {
                        var pos = site.at(cell.x(), cell.y(), cell.z());
                        check(level.getBlockState(pos).isAir(), "Occupied decor cell " + pos + " " + region);
                    }
                    site.decorPending = true;
                    OutpostScenery.install(level, site);
                    try {
                        checkScenery(level, site, region);
                    } catch (AssertionError error) {
                        failures.add(error.getMessage());
                    } finally {
                        clearPlan(level, site, region);
                    }
                });
            }
        }
        check(failures.isEmpty(), "Scenery failures " + failures);
    }

    private static void clearPlan(ServerLevel level, Site site, OutpostRegion region) {
        for (var cell : OutpostDecor.plan(region, site.variant).reversed()) {
            level.setBlock(site.at(cell.x(), cell.y(), cell.z()), Blocks.AIR.defaultBlockState(),
                    Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
    }

    private static final Map<OutpostRegion, ResourceKey<Biome>> REGIONS = Map.ofEntries(
            Map.entry(OutpostRegion.SNOW, Biomes.SNOWY_TAIGA),
            Map.entry(OutpostRegion.DESERT, Biomes.DESERT),
            Map.entry(OutpostRegion.BADLANDS, Biomes.BADLANDS),
            Map.entry(OutpostRegion.SAVANNA, Biomes.SAVANNA),
            Map.entry(OutpostRegion.TAIGA, Biomes.TAIGA),
            Map.entry(OutpostRegion.CHERRY, Biomes.CHERRY_GROVE),
            Map.entry(OutpostRegion.MEADOW, Biomes.MEADOW),
            Map.entry(OutpostRegion.MOUNTAIN, Biomes.STONY_PEAKS),
            Map.entry(OutpostRegion.FOREST, Biomes.FOREST),
            Map.entry(OutpostRegion.JUNGLE, Biomes.JUNGLE),
            Map.entry(OutpostRegion.PLAINS, Biomes.PLAINS),
            Map.entry(OutpostRegion.OTHER, Biomes.MUSHROOM_FIELDS));

    private static void checkBiomeFleets(TestServerContext server, BlockPos origin) {
        // Reuse the generated yard in the disposable world, holding layout, rotation and seed fixed.
        var center = server.computeOnServer(s -> {
            var level = s.overworld();
            var site = OutpostSites.get(level).all.get(origin);
            // The alert can leave drivers in either bay. End the combat fixture before
            // testing fresh deployments, which reject any occupant on a spawn pad.
            var crew = guards(level, site);
            for (var id : site.assets.values()) {
                var entity = level.getEntity(id);
                if (entity == null) continue;
                var box = entity.getBoundingBox();
                entity.discard();
                LoggerFactory.getLogger("jeg-gametest").info("OUTPOST cleared {} box={} occupants={}",
                        id, box, level.getEntities(entity, box, e -> e.isAlive() && !e.isSpectator()));
            }
            crew.forEach(Pillager::discard);
            return site.center;
        });
        String fill = "fillbiome " + (center.getX() - 6) + " " + (center.getY() - 6) + " " + (center.getZ() - 6)
                + " " + (center.getX() + 6) + " " + (center.getY() + 6) + " " + (center.getZ() + 6) + " ";
        record Case(ResourceKey<Biome> biome, EntityType<?> west, EntityType<?> east, EntityType<?> pad,
                    DyeColor first, DyeColor second) {}
        var hmg = ModEntities.PICKUP_HMG.get();
        var tow = ModEntities.PICKUP_TOW.get();
        var rocket = ModEntities.PICKUP_ROCKET.get();
        var cases = List.of(
                new Case(Biomes.SNOWY_TAIGA, hmg, tow, ModEntities.YX100.get(), DyeColor.LIGHT_BLUE, DyeColor.BLUE),
                new Case(Biomes.DESERT, tow, rocket, ModEntities.LAV150.get(), DyeColor.YELLOW, DyeColor.BROWN),
                new Case(Biomes.BADLANDS, hmg, rocket, ModEntities.TRUCK.get(), DyeColor.RED, DyeColor.LIGHT_GRAY),
                new Case(Biomes.SAVANNA, rocket, hmg, ModEntities.TRUCK.get(), DyeColor.ORANGE, DyeColor.GREEN),
                new Case(Biomes.TAIGA, rocket, tow, ModEntities.TRUCK.get(), DyeColor.GREEN, DyeColor.LIGHT_GRAY),
                new Case(Biomes.CHERRY_GROVE, tow, hmg, ModEntities.LAVAD.get(), DyeColor.PINK, DyeColor.PURPLE),
                new Case(Biomes.MEADOW, hmg, tow, ModEntities.LAV150.get(), DyeColor.LIME, DyeColor.PURPLE),
                new Case(Biomes.STONY_PEAKS, tow, rocket, ModEntities.LAV25.get(), DyeColor.GRAY, DyeColor.LIGHT_GRAY),
                new Case(Biomes.FOREST, rocket, hmg, ModEntities.LAV25.get(), DyeColor.GREEN, DyeColor.YELLOW),
                new Case(Biomes.JUNGLE, hmg, tow, ModEntities.LAV25.get(), DyeColor.LIME, DyeColor.BLACK),
                new Case(Biomes.PLAINS, tow, hmg, ModEntities.LAV150.get(), DyeColor.BLUE, DyeColor.LIGHT_GRAY),
                new Case(Biomes.MUSHROOM_FIELDS, hmg, rocket, ModEntities.LAVAD.get(), DyeColor.CYAN, DyeColor.ORANGE));
        for (var test : cases) {
            server.runCommand(fill + test.biome.identifier());
            server.runOnServer(s -> {
                var level = s.overworld();
                var yard = OutpostSites.get(level).all.get(origin);
                var site = new Site(origin, yard.rotation, Map.of(), true, 0, 0, yard.variant, Map.of());
                OutpostVehicles.tick(level, site, false);
                assets(level, site, test.biome, test.west, test.east, test.pad, test.first, test.second);
                var east = (VehicleEntity) level.getEntity(site.assets.remove("pickup_east"));
                var paint = east.paint();
                east.discard();
                var saved = Site.CODEC.encodeStart(JsonOps.INSTANCE, site).getOrThrow();
                var restored = Site.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow();
                OutpostVehicles.tick(level, restored, false);
                var retry = (VehicleEntity) level.getEntity(restored.assets.get("pickup_east"));
                check(retry != null && retry.getType() == test.east && retry.paint() == paint
                        && restored.assets.entrySet().containsAll(site.assets.entrySet()) && vehicles(level, restored) == 3,
                        "Unstable partial save for " + test.biome);
                restored.assets.values().forEach(id -> level.getEntity(id).discard());
            });
        }
        LoggerFactory.getLogger("jeg-gametest").info("OUTPOST same-layout biome fleets and partial save retries passed");
    }

    private static void checkCodec(Site site) {
        var json = Site.CODEC.encodeStart(JsonOps.INSTANCE, site).getOrThrow().getAsJsonObject();
        var restored = Site.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        check(!restored.decorPending && restored.variant == site.variant && restored.assets.equals(site.assets)
                && restored.homes.equals(site.homes) && restored.staffed, "Site save round trip failed");
        json.remove("decorPending");
        check(!Site.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow().decorPending, "Existing site marked fresh");
        json.remove("variant");
        json.remove("assets");
        var legacy = Site.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        check(!legacy.decorPending && legacy.variant == 0 && legacy.assets.isEmpty() && legacy.staffed && legacy.homes.equals(site.homes),
                "Legacy identity changed");
    }

    private static int vehicles(ServerLevel level, Site site) {
        return level.getEntitiesOfClass(VehicleEntity.class, new AABB(site.center).inflate(40),
                e -> e.entityTags().contains("jeg_outpost_vehicle")).size();
    }

    private static void assets(ServerLevel level, Site site, ResourceKey<Biome> biome, EntityType<?> westType,
                               EntityType<?> eastType, EntityType<?> padType, DyeColor first, DyeColor second) {
        check(level.getBiome(site.center).is(biome), "Unexpected center biome " + level.getBiome(site.center));
        check(site.assets.keySet().equals(Set.of("pickup_west", "pickup_east", "yx100", "sentry"))
                && site.assets.values().stream().distinct().count() == 4, "Missing assets " + site.assets);
        site.assets.forEach((key, id) -> {
            var entity = level.getEntity(id);
            String tag = key.equals("sentry") ? "jeg_outpost_sentry" : "jeg_outpost_vehicle";
            check(entity != null && entity.entityTags().contains(tag), "Missing tagged asset " + key);
        });
        check(vehicles(level, site) == 3, "Unexpected vehicle count");
        var west = (VehicleEntity) level.getEntity(site.assets.get("pickup_west"));
        var east = (VehicleEntity) level.getEntity(site.assets.get("pickup_east"));
        var pad = level.getEntity(site.assets.get("yx100")).getType();
        LoggerFactory.getLogger("jeg-gametest").info("OUTPOST biome={} west={} east={} pad={} paints={}/{}",
                biome.identifier(), west.getType(), east.getType(), pad, west.paint(), east.paint());
        check(west.getType() == westType && east.getType() == eastType && westType != eastType
                && west.paint() != null && east.paint() != null && west.paint() != east.paint()
                && ((west.paint() == first && east.paint() == second) || (west.paint() == second && east.paint() == first)),
                "Unexpected pickups for " + biome);
        check(pad == padType
                && level.getEntity(site.assets.get("sentry")).getType() == ModEntities.SENTRY.get(), "Wrong site assets");
        check(OutpostVehicles.hits(0.299F) && !OutpostVehicles.hits(0.300F)
                && OutpostVehicles.scaledDamage(10F) == 3F, "Camp sentry balance");
        LoggerFactory.getLogger("jeg-gametest").info("OUTPOST {}", OutpostGuards.status(level, site));
    }

    private static List<Pillager> guards(ServerLevel level, Site site) {
        var guards = level.getEntitiesOfClass(Pillager.class, new AABB(site.center).inflate(64),
                g -> g.entityTags().contains("jeg_outpost_guard"));
        check(guards.size() == 8 && site.homes.size() == 8 && guards.stream().allMatch(g ->
                site.homes.containsKey(g.getUUID()) && g.entityTags().contains("jeg_gunner_spawn_checked")),
                OutpostGuards.status(level, site));
        var items = guards.stream().map(g -> g.getMainHandItem().getItem()).toList();
        check(items.stream().allMatch(GunItem.class::isInstance) && items.stream().distinct().count() >= 3,
                "Unexpected guard equipment " + items);
        for (var guard : guards) {
            var goals = ((MobAccessor) guard).jeg$getGoalSelector().getAvailableGoals();
            check(goals.stream().filter(goal -> goal.getGoal() instanceof GunAttackGoal<?>).count() == 1,
                    "Missing or duplicate guard AI");
        }
        LoggerFactory.getLogger("jeg-gametest").info("OUTPOST equipped guards {}", items);
        return guards;
    }

    private static Holder.Reference<Structure> outpost(ServerLevel level) {
        return level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getOrThrow(BuiltinStructures.PILLAGER_OUTPOST);
    }

    private static void checkVanilla(ServerLevel level, boolean intentional) {
        check(level.getSeed() == Long.parseLong(SEED), "Unexpected seed " + level.getSeed());
        check(level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator, "Expected normal terrain");
        // Opt out where the enabled pack produces a Highland, separately from the 10% vanilla fixture.
        var pos = intentional ? VANILLA : SNOW;
        check(OutpostGeneration.vanilla(level.getSeed(), pos.x(), pos.z()) == intentional, "Wrong seed selection " + pos);
        var start = level.getChunk(pos.x(), pos.z()).getStartForStructure(outpost(level).value());
        check(start != null && start.isValid(), "Missing vanilla start at " + pos);
        check(OutpostGeneration.isIntentionalVanilla(start) == intentional, "Wrong vanilla marker at " + pos);
        var piece = (PoolElementStructurePiece) start.getPieces().getFirst();
        var id = ((SinglePoolElement) piece.getElement()).getTemplateLocation();
        check(id.toString().equals("minecraft:pillager_outpost/base_plate"),
                "Unexpected vanilla template " + id);
        check(!OutpostSites.get(level).all.containsKey(piece.getPosition()), "Vanilla start registered at " + pos);
        LoggerFactory.getLogger("jeg-gametest").info("OUTPOST vanilla start={} intentional={}", pos, intentional);
    }

    private static void checkLayouts(TestServerContext server) {
        Set<Integer> layouts = new HashSet<>();
        for (var pos : List.of(SNOW, new ChunkPos(359, -73), new ChunkPos(66, -320), new ChunkPos(-1624, 1764))) {
            layouts.add(server.computeOnServer(s -> {
                var level = s.overworld();
                return checkNatural(level, level.getChunk(pos.x(), pos.z()).getStartForStructure(outpost(level).value()));
            }));
        }
        check(layouts.equals(Set.of(1, 2, 3, 4)), "Missing natural layout, found " + layouts);
        LoggerFactory.getLogger("jeg-gametest").info("OUTPOST all four natural layouts passed");
    }

    private static int checkNatural(ServerLevel level, StructureStart start) {
        check(start != null && start.isValid(), "Missing natural start");
        var piece = (PoolElementStructurePiece) start.getPieces().getFirst();
        var id = ((SinglePoolElement) piece.getElement()).getTemplateLocation();
        var chunk = start.getChunkPos();
        var sites = OutpostSites.get(level).all;
        if (OutpostGeneration.isIntentionalVanilla(start)) {
            check(OutpostGeneration.vanilla(level.getSeed(), chunk.x(), chunk.z())
                    && id.toString().equals("minecraft:pillager_outpost/base_plate")
                    && !sites.containsKey(piece.getPosition()), "Invalid intentional vanilla start at " + chunk);
            return 0;
        }

        check(!OutpostGeneration.vanilla(level.getSeed(), chunk.x(), chunk.z()),
                "Missing intentional vanilla marker at " + chunk);
        boolean airfield = Reference.id("outpost/yard_airfield").equals(id);
        var origin = airfield ? piece.getPosition().offset(new BlockPos(16, 0, 32).rotate(piece.getRotation()))
                : piece.getPosition();
        var site = sites.get(origin);
        int width = airfield ? 80 : 48;
        var box = piece.getBoundingBox();
        check(site != null && site.variant >= 1 && site.variant <= 4 && site.rotation == piece.getRotation()
                && Reference.id("outpost/yard_" + Outposts.variantName(site.variant)).equals(id)
                && start.getPieces().size() == 1 && box.getXSpan() == width && box.getZSpan() == width,
                "Unexpected natural start " + chunk + " template=" + id);
        LoggerFactory.getLogger("jeg-gametest").info("OUTPOST natural start={} template={} center={} rotation={}",
                chunk, id, site.center.toShortString(), site.rotation);
        return site.variant;
    }

    private static void check(boolean ok, String message) {
        if (!ok) {
            LoggerFactory.getLogger("jeg-gametest").error("OUTPOST assertion failed: {}", message);
            throw new AssertionError(message);
        }
    }
}
