package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.outpost.OutpostDrivers.Bay;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Isolated reusable live test for all seven Cliff outpost vehicle slots:
 * pickup_a, pickup_b, pad_vehicle, truck, ah6_a, ah6_b, mi28.
 *
 * Phase 1 (NORMAL): ordinary alert dispatch (expects 3 helis + 1 ground bay).
 * Phase 2 (CONTROLLED_ISOLATION): tests each of the 4 ground bays individually by marking
 * the other 3 ground bays in site.lostAssets while keeping all 7 physical hulls in the motor hall.
 */
public final class OutpostCliffFleetClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final int BASE_Y = 100;
    private static final List<String> ALL_SLOTS = List.of(
            "ah6_a", "ah6_b", "mi28", "pickup_a", "pickup_b", "pad_vehicle", "truck");
    private static final List<String> GROUND_SLOTS = List.of(
            "pickup_a", "pickup_b", "pad_vehicle", "truck");

    private record SlotReport(
            String mode,
            String slot,
            String entityType,
            UUID vehicleUuid,
            UUID crewUuid,
            boolean siteOwnedCrew,
            boolean mounted,
            boolean clearedOrAtGate,
            boolean horizPursuitOrGateHold,
            boolean returned,
            boolean released,
            double maxHorizOffset,
            double maxYOffset,
            int maxLocalZ,
            int gateHoldTicks,
            String note) {}

    @Override
    public void runTest(ClientGameTestContext context) {
        List<SlotReport> reports = new ArrayList<>();
        reports.addAll(runNormalAlert(context));
        for (String groundSlot : GROUND_SLOTS) {
            reports.add(runControlledGroundSlot(context, groundSlot));
        }

        LOG.info("CLIFF_FLEET_SUMMARY count={}", reports.size());
        List<String> failures = new ArrayList<>();
        for (SlotReport r : reports) {
            LOG.info("CLIFF_FLEET_ROW mode={} slot={} type={} uuid={} crew={} siteCrew={} mounted={} clearedOrAtGate={} pursueOrHold={} returned={} released={} maxH={} maxY={} maxZ={} holdTicks={} note={}",
                    r.mode(), r.slot(), r.entityType(), r.vehicleUuid(), r.crewUuid(), r.siteOwnedCrew(),
                    r.mounted(), r.clearedOrAtGate(), r.horizPursuitOrGateHold(), r.returned(), r.released(),
                    String.format(java.util.Locale.ROOT, "%.2f", r.maxHorizOffset()),
                    String.format(java.util.Locale.ROOT, "%.2f", r.maxYOffset()),
                    r.maxLocalZ(), r.gateHoldTicks(), r.note());
            if (!r.siteOwnedCrew() || !r.mounted() || !r.clearedOrAtGate() || !r.horizPursuitOrGateHold()
                    || !r.returned() || !r.released()) {
                failures.add(r.mode() + ":" + r.slot() + "(" + r.note() + ")");
            }
        }
        if (!failures.isEmpty()) {
            throw new AssertionError("Cliff fleet failures: " + failures);
        }
        LOG.info("CLIFF_FLEET_COMPLETE all 7 slots verified");
    }

    private static List<SlotReport> runNormalAlert(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty normal");
            server.runCommand("gamerule spawn_mobs true");
            server.runCommand("effect give @a minecraft:resistance infinite 4 true");

            BlockPos origin = server.computeOnServer(s -> setupSite(s.overworld(), Rotation.NONE));
            BlockPos gateApproach = server.computeOnServer(s -> {
                var level = s.overworld();
                var site = OutpostSites.get(level).all.get(origin);
                return site.at(48, 1, 76);
            });
            server.runCommand("tp @a " + (gateApproach.getX() + 0.5) + " " + gateApproach.getY() + " " + (gateApproach.getZ() + 0.5) + " 180 0");
            for (int waited = 0; waited < 200; waited += 2) {
                context.waitTicks(2);
                boolean ticking = server.computeOnServer(s -> {
                    var level = s.overworld();
                    var site = OutpostSites.get(level).all.get(origin);
                    return level.isPositionEntityTicking(site.at(12, 1, 20))
                            && level.isPositionEntityTicking(site.at(25, 1, 20))
                            && level.isPositionEntityTicking(site.at(76, 1, 19))
                            && level.isPositionEntityTicking(site.at(49, 1, 10));
                });
                if (ticking) break;
            }
            context.waitTicks(10);

            for (int waited = 0; waited < 260; waited += 5) {
                context.waitTicks(5);
                boolean ready = server.computeOnServer(s -> {
                    var level = s.overworld();
                    var site = OutpostSites.get(level).all.get(origin);
                    return site.assets.keySet().containsAll(ALL_SLOTS);
                });
                if (ready) break;
            }
            Map<String, UUID> assets = server.computeOnServer(s -> {
                var level = s.overworld();
                var site = OutpostSites.get(level).all.get(origin);
                OutpostVehicles.tick(level, site, false);
                for (String key : ALL_SLOTS) {
                    UUID id = site.assets.get(key);
                    if (id == null || !(level.getEntity(id) instanceof VehicleEntity v)) {
                        throw new AssertionError("Missing cliff asset " + key + " assets=" + site.assets.keySet());
                    }
                    LOG.info("CLIFF_FLEET_INIT mode=NORMAL slot={} type={} uuid={} pos={} energy={}",
                            key, BuiltInRegistries.ENTITY_TYPE.getKey(v.getType()), id, v.position(), v.vehicleEnergy());
                }
                return Map.copyOf(site.assets);
            });

            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("gamemode survival @a");
            server.runOnServer(s -> {
                var level = s.overworld();
                var site = OutpostSites.get(level).all.get(origin);
                if (!OutpostGuards.raiseAlarm(level, site)) {
                    throw new AssertionError("Failed to raise cliff alarm");
                }
                OutpostResponse.scan(level, site);
            });

            Map<String, UUID> crew = new HashMap<>();
            Map<String, Boolean> siteCrew = new HashMap<>();
            Set<String> cleared = new HashSet<>();
            Set<String> pursueOrHold = new HashSet<>();
            Set<String> returned = new HashSet<>();
            Map<String, Double> maxH = new HashMap<>();
            Map<String, Double> maxY = new HashMap<>();
            Map<String, Integer> maxZ = new HashMap<>();
            Map<String, Integer> gateTicks = new HashMap<>();
            Map<String, String> types = new HashMap<>();
            boolean recalled = false;
            int recallTick = -1;

            for (int tick = 0; tick < 2000; tick += 4) {
                context.waitTicks(4);
                final int curTick = tick;
                final boolean isBack = recalled;
                server.runOnServer(s -> {
                    var level = s.overworld();
                    var site = OutpostSites.get(level).all.get(origin);
                    for (Bay bay : allBays(site)) {
                        String key = bay.key();
                        UUID id = assets.get(key);
                        if (!id.equals(site.assets.get(key))) {
                            throw new AssertionError("Asset UUID replaced for " + key);
                        }
                        VehicleEntity v = (VehicleEntity) level.getEntity(id);
                        if (v == null) continue;
                        types.putIfAbsent(key, BuiltInRegistries.ENTITY_TYPE.getKey(v.getType()).toString());
                        Vec3 off = v.position().subtract(bay.home(site));
                        BlockPos local = OutpostGuards.local(site, v.blockPosition());
                        maxH.merge(key, off.horizontalDistance(), Math::max);
                        maxY.merge(key, off.y, Math::max);
                        maxZ.merge(key, local.getZ(), Math::max);
                        boolean isAir = OutpostHelicopter.pads(site).contains(bay);
                        if (v.getControllingPassenger() instanceof Pillager pilot) {
                            if (crew.putIfAbsent(key, pilot.getUUID()) == null) {
                                boolean owned = site.homes.containsKey(pilot.getUUID());
                                siteCrew.put(key, owned);
                                LOG.info("CLIFF_FLEET_MOUNT mode=NORMAL slot={} pilot={} siteOwned={} pos={}",
                                        key, pilot.getUUID(), owned, v.position());
                            }
                            if (isAir) {
                                if (off.y > 56.0 && cleared.add(key)) {
                                    LOG.info("CLIFF_FLEET_SHAFT_CLEAR mode=NORMAL slot={} yOff={} pos={}",
                                            key, String.format(java.util.Locale.ROOT, "%.2f", off.y), v.position());
                                }
                                if (cleared.contains(key) && off.horizontalDistance() > 2.0 && pursueOrHold.add(key)) {
                                    LOG.info("CLIFF_FLEET_HORIZ_PURSUIT mode=NORMAL slot={} hOff={} pos={}",
                                            key, String.format(java.util.Locale.ROOT, "%.2f", off.horizontalDistance()), v.position());
                                }
                            } else {
                                boolean atGate = new OutpostDrivers.CliffDrive(site, bay).atGate(v);
                                if (atGate && cleared.add(key)) {
                                    LOG.info("CLIFF_FLEET_AT_GATE mode=NORMAL slot={} local={} pos={} status={}",
                                            key, local.toShortString(), v.position(), OutpostResponse.routeStatus(v));
                                }
                                if (atGate && OutpostResponse.routeStatus(v).startsWith("PURSUE")) {
                                    int ht = gateTicks.merge(key, 4, Integer::sum);
                                    if (ht >= 20 && pursueOrHold.add(key)) {
                                        LOG.info("CLIFF_FLEET_GATE_HOLD mode=NORMAL slot={} holdTicks={} local={}",
                                                key, ht, local.toShortString());
                                    }
                                }
                            }
                        }
                        if (!isBack && cleared.contains(key) && !v.isVehicle() && off.lengthSqr() < 2.25 && returned.add(key)) {
                            LOG.info("CLIFF_FLEET_RETURN_NATURAL mode=NORMAL slot={} local={} pos={}", key, local.toShortString(), v.position());
                        }
                        if (isBack && cleared.contains(key) && !v.isVehicle() && off.lengthSqr() < 2.25 && returned.add(key)) {
                            LOG.info("CLIFF_FLEET_RETURN mode=NORMAL slot={} local={} pos={}", key, local.toShortString(), v.position());
                        }
                    }
                    if (curTick == 20) {
                        long now = level.getGameTime();
                        for (Bay pad : OutpostHelicopter.pads(site)) {
                            VehicleEntity h = (VehicleEntity) level.getEntity(assets.get(pad.key()));
                            boolean rdy = OutpostHelicopter.ready(site, pad, h, now);
                            LOG.info("CLIFF_FLEET_HELI_DIAG slot={} ready={} alertLeft={} onGround={} energy={} yRot={} hDist={} activeDriver={}",
                                    pad.key(), rdy, site.alertUntil - now, h.onGround(), h.vehicleEnergy(),
                                    h.getYRot(), h.position().subtract(pad.home(site)).horizontalDistance(), h.isVehicle());
                            if (!rdy) {
                                int radius = pad.key().equals("mi28") ? 11 : 6;
                                int tail = pad.key().equals("mi28") ? 15 : 8;
                                for (int x = -radius; x <= radius; x++) {
                                    for (int z = -tail; z <= radius; z++) {
                                        var p = site.at(pad.x() + x, 1, pad.z() + z);
                                        int top = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, p.getX(), p.getZ());
                                        if (top > p.getY()) {
                                            LOG.info("CLIFF_FLEET_HELI_BLOCKER slot={} local=({},{},{}) topY={} block={}",
                                                    pad.key(), pad.x() + x, top - 1, pad.z() + z, top,
                                                    level.getBlockState(new BlockPos(p.getX(), top - 1, p.getZ())));
                                            x = radius + 1;
                                            break;
                                        }
                                    }
                                }
                            }
                        }
                    }
                });
                if (!recalled && pursueOrHold.containsAll(List.of("ah6_a", "ah6_b", "mi28")) && pursueOrHold.size() >= 4) {
                    recalled = true;
                    recallTick = tick;
                    server.runCommand("gamemode creative @a");
                }
                if (recalled && tick - recallTick >= 80 && returned.equals(cleared)) {
                    boolean allReleased = server.computeOnServer(s -> {
                        var level = s.overworld();
                        for (String key : cleared) {
                            UUID pid = crew.get(key);
                            if (!(level.getEntity(pid) instanceof Pillager p) || !p.isAlive() || p.isPassenger() || OutpostResponse.assigned(p)) {
                                return false;
                            }
                        }
                        return true;
                    });
                    if (allReleased) break;
                }
            }

            List<SlotReport> out = new ArrayList<>();
            Map<String, Boolean> releasedMap = server.computeOnServer(s -> {
                var level = s.overworld();
                Map<String, Boolean> m = new HashMap<>();
                for (String key : cleared) {
                    UUID pid = crew.get(key);
                    boolean rel = pid != null && level.getEntity(pid) instanceof Pillager p
                            && p.isAlive() && !p.isPassenger() && !OutpostResponse.assigned(p);
                    m.put(key, rel);
                }
                return m;
            });

            for (String key : List.of("ah6_a", "ah6_b", "mi28")) {
                out.add(new SlotReport(
                        "NORMAL", key, types.getOrDefault(key, "?"), assets.get(key), crew.get(key),
                        siteCrew.getOrDefault(key, false), crew.containsKey(key),
                        cleared.contains(key), pursueOrHold.contains(key),
                        returned.contains(key), releasedMap.getOrDefault(key, false),
                        maxH.getOrDefault(key, 0.0), maxY.getOrDefault(key, 0.0),
                        maxZ.getOrDefault(key, 0), gateTicks.getOrDefault(key, 0),
                        pursueOrHold.contains(key) ? "ok_shaft_and_pursuit" : "incomplete_air"));
            }
            for (String key : GROUND_SLOTS) {
                if (crew.containsKey(key)) {
                    out.add(new SlotReport(
                            "NORMAL", key, types.getOrDefault(key, "?"), assets.get(key), crew.get(key),
                            siteCrew.getOrDefault(key, false), true,
                            cleared.contains(key), pursueOrHold.contains(key),
                            returned.contains(key), releasedMap.getOrDefault(key, false),
                            maxH.getOrDefault(key, 0.0), maxY.getOrDefault(key, 0.0),
                            maxZ.getOrDefault(key, 0), gateTicks.getOrDefault(key, 0),
                            pursueOrHold.contains(key) ? "ok_internal_gate_hold" : "no_gate_hold"));
                } else {
                    LOG.info("CLIFF_FLEET_UNPICKED mode=NORMAL slot={} (single-gate policy allows 1 active ground bay)", key);
                }
            }
            return out;
        }
    }

    private static SlotReport runControlledGroundSlot(ClientGameTestContext context, String targetKey) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty normal");
            server.runCommand("gamerule spawn_mobs true");
            server.runCommand("effect give @a minecraft:resistance infinite 4 true");

            BlockPos origin = server.computeOnServer(s -> setupSite(s.overworld(), Rotation.NONE));
            BlockPos gateApproach = server.computeOnServer(s -> {
                var level = s.overworld();
                var site = OutpostSites.get(level).all.get(origin);
                return site.at(48, 1, 76);
            });
            server.runCommand("tp @a " + (gateApproach.getX() + 0.5) + " " + gateApproach.getY() + " " + (gateApproach.getZ() + 0.5) + " 180 0");
            for (int waited = 0; waited < 200; waited += 2) {
                context.waitTicks(2);
                boolean ticking = server.computeOnServer(s -> {
                    var level = s.overworld();
                    var site = OutpostSites.get(level).all.get(origin);
                    return level.isPositionEntityTicking(site.at(12, 1, 20))
                            && level.isPositionEntityTicking(site.at(25, 1, 20))
                            && level.isPositionEntityTicking(site.at(76, 1, 19))
                            && level.isPositionEntityTicking(site.at(49, 1, 10));
                });
                if (ticking) break;
            }
            context.waitTicks(10);

            for (int waited = 0; waited < 260; waited += 5) {
                context.waitTicks(5);
                boolean ready = server.computeOnServer(s -> {
                    var level = s.overworld();
                    var site = OutpostSites.get(level).all.get(origin);
                    return site.assets.keySet().containsAll(ALL_SLOTS);
                });
                if (ready) break;
            }
            Map<String, UUID> assets = server.computeOnServer(s -> {
                var level = s.overworld();
                var site = OutpostSites.get(level).all.get(origin);
                OutpostVehicles.tick(level, site, false);
                for (String key : ALL_SLOTS) {
                    UUID id = site.assets.get(key);
                    if (id == null) throw new AssertionError("Missing cliff asset " + key + " assets=" + site.assets.keySet());
                }
                // Controlled bay isolation: mark the other 3 ground bays in site.lostAssets while keeping all 7 physical hulls in place.
                for (String other : GROUND_SLOTS) {
                    if (!other.equals(targetKey)) {
                        site.lostAssets.put(site.assets.get(other), Boolean.TRUE);
                    }
                }
                VehicleEntity tv = (VehicleEntity) level.getEntity(site.assets.get(targetKey));
                LOG.info("CLIFF_FLEET_INIT mode=CONTROLLED_{} slot={} type={} uuid={} pos={} energy={}",
                        targetKey, targetKey, BuiltInRegistries.ENTITY_TYPE.getKey(tv.getType()),
                        tv.getUUID(), tv.position(), tv.vehicleEnergy());
                return Map.copyOf(site.assets);
            });

            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("gamemode survival @a");
            server.runOnServer(s -> {
                var level = s.overworld();
                var site = OutpostSites.get(level).all.get(origin);
                OutpostResponse.scan(level, site);
            });

            Bay targetBay = OutpostDrivers.CLIFF_BAYS.stream()
                    .filter(b -> b.key().equals(targetKey))
                    .findFirst().orElseThrow();
            UUID targetUuid = assets.get(targetKey);
            UUID[] crewUuid = new UUID[1];
            boolean[] siteOwned = new boolean[1];
            boolean[] atGateFlag = new boolean[1];
            boolean[] gateHoldFlag = new boolean[1];
            boolean[] returned = new boolean[1];
            double[] maxH = new double[1];
            double[] maxY = new double[1];
            int[] maxZ = new int[1];
            int[] gateHoldTicks = new int[1];
            String[] typeName = new String[]{"?"};
            String[] lastStatus = new String[]{"init"};
            boolean switchedCreative = false;

            for (int tick = 0; tick < 2000; tick += 4) {
                context.waitTicks(4);
                final int curTick = tick;
                final boolean isReturning = switchedCreative;
                server.runOnServer(s -> {
                    var level = s.overworld();
                    var site = OutpostSites.get(level).all.get(origin);
                    // Confirm all other hulls remain physically present throughout the controlled trial.
                    for (String other : ALL_SLOTS) {
                        if (!other.equals(targetKey)) {
                            UUID oid = assets.get(other);
                            if (!oid.equals(site.assets.get(other)) || !(level.getEntity(oid) instanceof VehicleEntity ov) || !ov.isAlive()) {
                                throw new AssertionError("Other hull missing during controlled trial " + targetKey + ": " + other);
                            }
                        }
                    }
                    if (!targetUuid.equals(site.assets.get(targetKey))) {
                        throw new AssertionError("Target UUID replaced for " + targetKey);
                    }
                    VehicleEntity v = (VehicleEntity) level.getEntity(targetUuid);
                    if (v == null) return;
                    typeName[0] = BuiltInRegistries.ENTITY_TYPE.getKey(v.getType()).toString();
                    Vec3 off = v.position().subtract(targetBay.home(site));
                    BlockPos local = OutpostGuards.local(site, v.blockPosition());
                    maxH[0] = Math.max(maxH[0], off.horizontalDistance());
                    maxY[0] = Math.max(maxY[0], off.y);
                    maxZ[0] = Math.max(maxZ[0], local.getZ());
                    lastStatus[0] = OutpostResponse.routeStatus(v);
                    if (v.getControllingPassenger() instanceof Pillager pilot) {
                        if (crewUuid[0] == null) {
                            crewUuid[0] = pilot.getUUID();
                            siteOwned[0] = site.homes.containsKey(crewUuid[0]);
                            LOG.info("CLIFF_FLEET_MOUNT mode=CONTROLLED_{} slot={} pilot={} siteOwned={} pos={}",
                                    targetKey, targetKey, crewUuid[0], siteOwned[0], v.position());
                        }
                        boolean atGate = new OutpostDrivers.CliffDrive(site, targetBay).atGate(v);
                        if (atGate && !atGateFlag[0]) {
                            atGateFlag[0] = true;
                            LOG.info("CLIFF_FLEET_AT_GATE mode=CONTROLLED_{} slot={} local={} pos={} status={}",
                                    targetKey, targetKey, local.toShortString(), v.position(), lastStatus[0]);
                        }
                        if (atGate && lastStatus[0].startsWith("PURSUE")) {
                            gateHoldTicks[0] += 4;
                            if (gateHoldTicks[0] >= 20 && !gateHoldFlag[0]) {
                                gateHoldFlag[0] = true;
                                LOG.info("CLIFF_FLEET_GATE_HOLD mode=CONTROLLED_{} slot={} holdTicks={} local={}",
                                        targetKey, targetKey, gateHoldTicks[0], local.toShortString());
                            }
                        }
                    }
                    if (isReturning && atGateFlag[0] && !v.isVehicle() && off.lengthSqr() < 2.25 && !returned[0]) {
                        returned[0] = true;
                        LOG.info("CLIFF_FLEET_RETURN mode=CONTROLLED_{} slot={} local={} pos={}",
                                targetKey, targetKey, local.toShortString(), v.position());
                    }
                    if (curTick % 120 == 0) {
                        LOG.info("CLIFF_FLEET_TRACE mode=CONTROLLED_{} tick={} local={} status={}",
                                targetKey, curTick, local.toShortString(), lastStatus[0]);
                    }
                });
                if (!switchedCreative && gateHoldFlag[0]) {
                    switchedCreative = true;
                    server.runCommand("gamemode creative @a");
                }
                if (switchedCreative && returned[0]) {
                    boolean rel = server.computeOnServer(s -> {
                        var level = s.overworld();
                        return crewUuid[0] != null && level.getEntity(crewUuid[0]) instanceof Pillager p
                                && p.isAlive() && !p.isPassenger() && !OutpostResponse.assigned(p);
                    });
                    if (rel) break;
                }
            }

            boolean released = server.computeOnServer(s -> {
                var level = s.overworld();
                return crewUuid[0] != null && level.getEntity(crewUuid[0]) instanceof Pillager p
                        && p.isAlive() && !p.isPassenger() && !OutpostResponse.assigned(p);
            });
            String note = (siteOwned[0] && crewUuid[0] != null && atGateFlag[0] && gateHoldFlag[0] && returned[0] && released)
                    ? "ok_controlled_isolation"
                    : "status=" + lastStatus[0];
            return new SlotReport(
                    "CONTROLLED_ISOLATION", targetKey, typeName[0], targetUuid, crewUuid[0],
                    siteOwned[0], crewUuid[0] != null, atGateFlag[0], gateHoldFlag[0],
                    returned[0], released, maxH[0], maxY[0], maxZ[0], gateHoldTicks[0], note);
        }
    }

    private static List<Bay> allBays(Site site) {
        return java.util.stream.Stream.concat(
                OutpostHelicopter.pads(site).stream(),
                OutpostDrivers.CLIFF_BAYS.stream()).toList();
    }

    private static BlockPos setupSite(ServerLevel level, Rotation rotation) {
        var id = Reference.id("outpost/v2/cliff/yard_cliff");
        var template = level.getStructureManager().get(id).orElseThrow();
        int slot = rotation.ordinal();
        var origin = new BlockPos(-4000 + slot * 400, BASE_Y, -4000);
        mountain(level, origin, rotation);
        var settings = new StructurePlaceSettings().setRotation(rotation).setKnownShape(true);
        if (!template.placeInWorld(level, origin, origin, settings, level.getRandom(), Block.UPDATE_CLIENTS)) {
            throw new AssertionError("Failed to place yard_cliff " + rotation);
        }
        var site = OutpostSites.get(level).register(level, origin, rotation, Outposts.CLIFF, true,
                new OutpostProfile(2, slot, OutpostRegion.SNOW, 34, true, Optional.empty()));
        OutpostScenery.install(level, site);
        OutpostGuards.staff(level, site);
        return origin;
    }

    private static void mountain(ServerLevel level, BlockPos origin, Rotation rotation) {
        var corners = List.of(origin, origin.offset(new BlockPos(95, 55, 71).rotate(rotation)));
        int minX = Math.min(corners.get(0).getX(), corners.get(1).getX()) - 20;
        int maxX = Math.max(corners.get(0).getX(), corners.get(1).getX()) + 20;
        int minZ = Math.min(corners.get(0).getZ(), corners.get(1).getZ()) - 20;
        int maxZ = Math.max(corners.get(0).getZ(), corners.get(1).getZ()) + 20;
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                level.getChunk(cx, cz);
            }
        }
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = BASE_Y - 2; y <= BASE_Y + 70; y++) {
                    level.setBlock(new BlockPos(x, y, z),
                            y < BASE_Y ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(),
                            Block.UPDATE_CLIENTS);
                }
            }
        }
        for (int lx = -16; lx <= 111; lx++) {
            for (int lz = -16; lz <= 36; lz++) {
                // Keep mountain rock within template height (0..55) so shafts open to the sky as in natural cliff placement.
                for (int ly = 0; ly <= 55; ly++) {
                    level.setBlock(origin.offset(new BlockPos(lx, ly, lz).rotate(rotation)),
                            Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
        }
    }
}
