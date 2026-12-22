package ttv.migami.jeg.outpost;

import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public final class OutpostCliffSortieClientGameTest implements FabricClientGameTest {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private Site site;
    private final String[] keys = {"pickup_a", "ah6_a", "mi28"};
    private final boolean[] away = new boolean[3];
    private final boolean[] parked = new boolean[3];
    private final UUID[] crew = new UUID[3];
    private long start;
    private int report;
    private long recall;
    private UUID diverted;
    private boolean apronBlocked;
    private boolean reopened;
    private enum Scenario { NORMAL, DIVERT, REOPEN }

    @Override
    public void runTest(ClientGameTestContext context) {
        for (var scenario : Scenario.values()) new OutpostCliffSortieClientGameTest().runSortie(context, scenario);
    }

    private void runSortie(ClientGameTestContext context, Scenario scenario) {
        boolean obstruct = scenario != Scenario.NORMAL;
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty normal");
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("forceload add -64 -64 63 63");
            server.runCommand("effect give @a minecraft:resistance infinite 4 true");
            server.runCommand("tp @a -29.5 2 -7.5");
            context.waitTicks(35);
            server.runOnServer(s -> setup(s.overworld()));
            context.waitTicks(15);
            server.runCommand("tp @a -29.5 1 -7.5");
            server.runCommand("gamemode survival @a");
            server.runOnServer(s -> {
                start = s.overworld().getGameTime();
                site.alertUntil = start + 900;
                OutpostResponse.scan(s.overworld(), site);
            });
            while (!server.computeOnServer(s -> sample(s.overworld(), false))) context.waitTicks(3);
            if (obstruct) server.runOnServer(s -> {
                var level = s.overworld();
                recall = level.getGameTime();
                if (scenario == Scenario.DIVERT) diverted = asset(level, "mi28").getUUID();
                for (int x : new int[]{12, 76}) {
                    var pos = site.at(x, 32, 20);
                    check(level.isEmptyBlock(pos) && level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2), "obstruction");
                }
            });
            server.runCommand("gamemode creative @a");
            if (obstruct) {
                context.waitTicks(130);
                server.runOnServer(s -> {
                    var level = s.overworld();
                    for (int i = 1; i <= 2; i++) {
                        var heli = asset(level, keys[i]);
                        var pad = OutpostHelicopter.pads(site).get(i == 1 ? 0 : 2).home(site);
                        check(heli.getY() > pad.y + 56 && heli.position().subtract(pad).horizontalDistance() < .35
                                && heli.isVehicle(), "unsafe blocked approach " + keys[i]);
                        LOG.info("CLIFF HOLD {} elapsed={} position={}", keys[i], level.getGameTime() - recall, heli.position());
                    }
                    level.removeBlock(site.at(12, 32, 20), false);
                });
            }
            while (!server.computeOnServer(s -> {
                if (scenario == Scenario.REOPEN) checkDiversion(s.overworld());
                return sample(s.overworld(), true);
            })) context.waitTicks(3);
            if (obstruct) while (server.computeOnServer(s -> s.overworld().getGameTime() - recall < 680)) context.waitTicks(5);
            context.waitTicks(40);
            server.runOnServer(s -> {
                var level = s.overworld();
                OutpostResponse.scan(level, site);
                if (scenario == Scenario.REOPEN) {
                    check(reopened && site.lostAssets.isEmpty(), "reopened shaft loss");
                    for (int x : new int[]{66, 46})
                        check(level.getBlockState(site.at(x, 32, 59)).is(Blocks.STONE), "apron damaged");
                }
                if (scenario == Scenario.DIVERT) {
                    check(level.getBlockState(site.at(76, 32, 20)).is(Blocks.STONE), "obstruction damaged");
                    check(site.lostAssets.size() == 1 && Boolean.TRUE.equals(site.lostAssets.get(diverted))
                            && diverted.equals(site.assets.get("mi28")), "duplicate or missing loss");
                    check(!asset(level, "mi28").entityTags().contains("jeg_outpost_vehicle"), "still owned");
                }
                if (obstruct) {
                    var area = asset(level, "mi28").getBoundingBox().inflate(100);
                    check(level.getEntitiesOfClass(VehicleEntity.class, area, v -> v.getType() == ModEntities.MI28.get()
                            || v.getType() == ModEntities.AH6.get()).size() == 3, "aircraft count");
                    check(level.getEntitiesOfClass(Pillager.class, area, p -> p.entityTags().contains(OutpostGuards.MARK))
                            .size() == 3, "pilot count");
                    check(level.getEntity(crew[2]) instanceof Pillager p && p.isAlive() && !p.isPassenger()
                            && !OutpostResponse.assigned(p), "pilot not released");
                }
                for (String key : keys) {
                    var v = asset(level, key);
                    check(!v.isVehicle() && OutpostResponse.routeStatus(v).equals("released"), "reactivated " + key);
                    check(!v.getPersistentData().contains("JEGEnemyVehicleTarget"), "stale target " + key);
                }
            });
            LOG.info(switch (scenario) {
                case NORMAL -> "CLIFF SORTIE COMPLETE";
                case DIVERT -> "CLIFF OBSTRUCTION COMPLETE";
                case REOPEN -> "CLIFF REOPEN COMPLETE";
            });
        }
    }

    private void checkDiversion(ServerLevel level) {
        if (reopened) return;
        var heli = asset(level, "mi28");
        long elapsed = level.getGameTime() - recall;
        check(heli.getY() > site.at(76, 56, 20).getY() && heli.isVehicle(), "unsafe blocked diversion");
        if (!apronBlocked && OutpostGuards.local(site, heli.blockPosition()).getZ() >= 42) {
            for (int x : new int[]{66, 46}) {
                var pos = site.at(x, 32, 59);
                check(level.isEmptyBlock(pos) && level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2), "apron block");
            }
            apronBlocked = true;
            LOG.info("CLIFF DIVERSION BLOCKED elapsed={} position={}", elapsed, heli.position());
        }
        if (elapsed >= 680) {
            check(apronBlocked && level.removeBlock(site.at(76, 32, 20), false), "no diversion");
            reopened = true;
            LOG.info("CLIFF REOPEN elapsed={} position={}", elapsed, heli.position());
        }
    }

    private void setup(ServerLevel level) {
        var origin = new BlockPos(36, 0, -48);
        var rotation = Rotation.CLOCKWISE_90;
        var template = level.getStructureManager().get(Reference.id("outpost/v2/cliff/yard_cliff")).orElseThrow();
        check(template.placeInWorld(level, origin, origin, new StructurePlaceSettings().setRotation(rotation)
                .setKnownShape(true), level.getRandom(), Block.UPDATE_CLIENTS), "template");
        site = OutpostSites.get(level).register(level, origin, rotation, Outposts.CLIFF, true,
                new OutpostProfile(2, 271, OutpostRegion.MOUNTAIN, 42, true, Optional.empty()));
        site.staffed = site.expandedRoster = site.rosterChecked = true;
        site.decorPending = false;
        for (var pad : OutpostHelicopter.pads(site)) {
            OutpostVehicles.placeAt(level, site, false, pad.key(),
                    pad.key().equals("mi28") ? ModEntities.MI28.get() : ModEntities.AH6.get(),
                    site.at(pad.x(), 1, pad.z()), 90);
            asset(level, pad.key());
            int radius = pad.key().equals("mi28") ? 12 : 7;
            for (int z = 8; z < 30; z++) {
                if (pad.x() != 12) level.setBlock(site.at(pad.x()+radius, 35, z), Blocks.STONE.defaultBlockState(), 2);
            }
        }
        level.setBlock(site.at(28, 38, 20), Blocks.STONE.defaultBlockState(), 2);
        OutpostVehicles.placeAt(level, site, false, "sentry_hall", ModEntities.SENTRY.get(), site.at(34, 1, 30), 90);
        OutpostVehicles.placeAt(level, site, false, "pickup_a", ModEntities.PICKUP_HMG.get(), site.at(36, 1, 20), 90);
        asset(level, "sentry_hall");
        for (int x : new int[]{16, 39, 72}) {
            var guard = EntityType.PILLAGER.create(level, EntitySpawnReason.STRUCTURE);
            var home = site.at(x, 1, 24);
            guard.snapTo(home, 90, 0);
            guard.addTag(OutpostGuards.MARK);
            guard.setPersistenceRequired();
            check(level.addFreshEntity(guard), "guard");
            site.homes.put(guard.getUUID(), home);
        }
    }

    private VehicleEntity asset(ServerLevel level, String key) {
        var id = site.assets.get(key);
        check(id != null && level.getEntity(id) instanceof VehicleEntity, "missing " + key);
        return (VehicleEntity) level.getEntity(id);
    }

    private boolean sample(ServerLevel level, boolean back) {
        long ticks = level.getGameTime() - start;
        check(diverted == null || level.getGameTime() - recall < 660, "blocked beyond recall deadline " + OutpostResponse.status(site));
        check(ticks < (back ? 1900 : 880), "timeout " + OutpostResponse.status(site));
        check(!asset(level, "ah6_b").isVehicle(), "blocked shaft");
        boolean done = true;
        for (int i = 0; i < keys.length; i++) {
            String key = keys[i];
            var v = asset(level, key);
            var bay = i == 0 ? OutpostDrivers.CLIFF_BAYS.getFirst() : OutpostHelicopter.pads(site).get(i == 1 ? 0 : 2);
            var local = OutpostGuards.local(site, v.blockPosition());
            var offset = v.position().subtract(bay.home(site));
            if (ticks >= report) LOG.info("CLIFF {} {} {} {} {}", ticks, key, offset, v.propellerSpeed(), OutpostResponse.routeStatus(v));
            boolean alternate = v.getUUID().equals(diverted);
            check(!v.isWrecked() && (alternate && !v.isVehicle() || !site.lostAssets.containsKey(v.getUUID())), key + " lost");
            var landing = alternate ? site.at(66, 1, 59).getBottomCenter() : bay.home(site);
            var error = v.position().subtract(landing);
            if (i > 0 && offset.y < 56) check(error.horizontalDistance() < .35, "shaft drift " + key + offset);
            if (v.isVehicle()) {
                check(v.getControllingPassenger() instanceof Pillager, "driver");
                var id = v.getControllingPassenger().getUUID();
                if (crew[i] == null) {
                    for (UUID other : crew) check(!id.equals(other), "shared crew " + id);
                    crew[i] = id;
                    LOG.info("CLIFF BOARD {} vehicle={} guard={}", key, v.getUUID(), id);
                }
                check(id.equals(crew[i]) && site.homes.containsKey(id) && !parked[i], "crew changed " + key);
                if (!away[i] && (i == 0 ? local.getZ() >= 66 : offset.y > 56 && offset.horizontalDistance() > 20)) {
                    var target = v.getPersistentData().getString("JEGEnemyVehicleTarget").orElse("");
                    if (i > 0) check(target.equals(level.players().getFirst().getUUID().toString()), "no target " + key);
                    LOG.info("CLIFF AWAY {} local={} target={}", key, local, target);
                    away[i] = true;
                }
            } else if (away[i]) {
                check(v.onGround() && error.horizontalDistance() < .9, key + " stranded " + offset);
                if (!parked[i] && recall != 0 && i > 0)
                    LOG.info("CLIFF RECOVERY {} elapsed={} local={} alternate={}", key, level.getGameTime() - recall, local, alternate);
                if (!parked[i]) LOG.info("CLIFF PARK {} offset={} guard={}", key, offset, crew[i]);
                parked[i] = true;
            }
            done &= back ? parked[i] : away[i];
        }
        if (ticks >= report) report += 80;
        return done;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
