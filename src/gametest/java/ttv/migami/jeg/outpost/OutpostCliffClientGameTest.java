package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.UUID;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.outpost.OutpostSites.Site;

/**
 * Cliff airbase fixture: the yard_cliff template is pasted into a hand-built mountain in all four rotations and checked
 * against the coordinate table in design/pillager-outposts/regional-contract.md. This is a placement fixture, not
 * natural generation: a natural cliff start is proven separately by the terrain search and a real-seed census.
 */
public final class OutpostCliffClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final int BASE_Y = 100;
    private static final List<BlockPos> HOMES = List.of(new BlockPos(30, 1, 48), new BlockPos(66, 1, 48),
            new BlockPos(40, 1, 30), new BlockPos(56, 1, 30), new BlockPos(14, 13, 33), new BlockPos(82, 13, 33),
            new BlockPos(30, 19, 41));

    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("gamerule spawn_mobs true");
            for (var rotation : Rotation.values()) {
                var origin = server.computeOnServer(s -> run(s.overworld(), rotation));
                var post = origin.offset(HOMES.getLast().rotate(rotation));
                for (int waited = 0; waited < 200; waited += 2) {
                    context.waitTicks(2);
                    if (server.computeOnServer(s -> s.overworld().isPositionEntityTicking(post))) break;
                }
                server.runOnServer(s -> {
                    var level = s.overworld();
                    rebuild(level, OutpostSites.get(level).all.get(origin));
                });
            }
            LOG.info("CLIFF COMPLETE geometry, roster and rebuild in four rotations");
        }
    }

    static void dispatch(ClientGameTestContext context, TestServerContext server, BlockPos origin) {
        server.runCommand("effect give @a minecraft:resistance infinite 4 true");
        server.runCommand("gamerule spawn_mobs false");
        server.runCommand("tp @a -1110.5 69 10325.5");
        context.waitTicks(40);
        var crew = new HashMap<String, UUID>();
        var away = new HashSet<String>();
        var gateSince = new HashMap<String, Long>();
        var gateLast = new HashMap<String, Long>();
        var returned = new HashSet<String>();
        var barrier = new HashMap<BlockPos, BlockState>();
        var assets = server.computeOnServer(s -> {
            var level = s.overworld();
            var site = OutpostSites.get(level).all.get(origin);
            var bay = OutpostHelicopter.pads(site).get(1);
            var heli = (VehicleEntity) level.getEntity(site.assets.get(bay.key()));
            long now = level.getGameTime();
            var p = site.at(21, 1, 16);
            var snow = Blocks.SNOW.defaultBlockState();
            check(level.isEmptyBlock(p) && level.isEmptyBlock(p.above(12)), "unexpected shaft obstruction");
            level.setBlock(p, snow.setValue(SnowLayerBlock.LAYERS, 2), Block.UPDATE_CLIENTS);
            check(!OutpostHelicopter.ready(site, bay, heli, now), "deep snow ignored");
            level.setBlock(p, snow, Block.UPDATE_CLIENTS);
            level.setBlock(p.above(12), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            check(!OutpostHelicopter.ready(site, bay, heli, now), "overhead obstruction ignored");
            level.removeBlock(p.above(12), false);
            check(OutpostHelicopter.ready(site, bay, heli, now), "single snow layer blocked shaft");
            check(OutpostGuards.raiseAlarm(level, site), "cliff alert");
            return Map.copyOf(site.assets);
        });
        server.runCommand("gamemode survival @a");
        int recall = -1;
        for (int tick = 0; tick < 1500;) {
            int interval = recall < 0 && !gateSince.isEmpty() ? 1 : 5;
            context.waitTicks(interval);
            tick += interval;
            boolean back = recall >= 0;
            server.runOnServer(s -> {
                var level = s.overworld();
                var site = OutpostSites.get(level).all.get(origin);
                for (var bay : java.util.stream.Stream.concat(OutpostHelicopter.pads(site).stream(),
                        OutpostDrivers.CLIFF_BAYS.stream()).toList()) {
                    String key = bay.key();
                    var id = assets.get(key);
                    check(id != null && id.equals(site.assets.get(key)), "missing or replaced " + key);
                    var v = (VehicleEntity) level.getEntity(id);
                    check(v != null && !v.isWrecked() && !site.lostAssets.containsKey(id), "lost " + key);
                    var offset = v.position().subtract(bay.home(site));
                    var local = OutpostGuards.local(site, v.blockPosition());
                    if (v.getControllingPassenger() instanceof Pillager pilot) {
                        crew.putIfAbsent(key, pilot.getUUID());
                        check(crew.get(key).equals(pilot.getUUID()) && site.homes.containsKey(pilot.getUUID()), "crew " + key);
                        boolean air = OutpostHelicopter.pads(site).contains(bay);
                        boolean dispatched = offset.y > 56;
                        if (!air) {
                            boolean responding = new OutpostDrivers.CliffDrive(site, bay).atGate(v)
                                    && OutpostResponse.routeStatus(v).startsWith("PURSUE");
                            long now = level.getGameTime();
                            if (!responding) gateSince.remove(key);
                            else {
                                if (gateLast.getOrDefault(key, -1L) < now - 1) gateSince.remove(key);
                                gateSince.putIfAbsent(key, now);
                                gateLast.put(key, now);
                            }
                            dispatched = responding && level.getGameTime() - gateSince.get(key) >= 20;
                            if (dispatched && !away.contains(key)) LOG.info("CLIFF gate {} mounted {}..{} pos={}",
                                    key, gateSince.get(key), level.getGameTime(), v.position());
                        }
                        if (dispatched && away.add(key))
                            LOG.info("CLIFF generated away {} {} {}", key, local, pilot.getUUID());
                        if (back && away.contains(key) && offset.lengthSqr() < 2.25 && returned.add(key))
                            LOG.info("CLIFF generated home {} {} {}", key, local, pilot.getUUID());
                    } else {
                        gateSince.remove(key);
                        if (away.contains(key)) check(returned.contains(key) && v.onGround() && offset.lengthSqr() < 2.25,
                                "abandoned " + key + local);
                    }
                }
            });
            if (!back && away.containsAll(List.of("ah6_a", "ah6_b", "mi28")) && away.size() == 4) {
                recall = tick;
                server.runOnServer(s -> {
                    var level = s.overworld();
                    var site = OutpostSites.get(level).all.get(origin);
                    for (int x = 44; x <= 51; x++) {
                        var pos = site.at(x, 1, 60);
                        barrier.put(pos, level.getBlockState(pos));
                        level.setBlock(pos, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                });
                server.runCommand("gamemode creative @a");
            }
            if (back && tick - recall == 200) server.runOnServer(s ->
                    barrier.forEach((pos, state) -> s.overworld().setBlock(pos, state, Block.UPDATE_CLIENTS)));
            if (back && tick - recall >= 200 && returned.equals(away) && server.computeOnServer(s ->
                    away.stream().allMatch(k -> !s.overworld().getEntity(assets.get(k)).isVehicle()))) {
                server.runOnServer(s -> {
                    var level = s.overworld();
                    var site = OutpostSites.get(level).all.get(origin);
                    check(level.getBlockState(site.at(21, 1, 16)).is(Blocks.SNOW), "snow removed");
                    for (var key : away) check(level.getEntity(crew.get(key)) instanceof Pillager pilot
                            && pilot.isAlive() && !pilot.isPassenger() && !OutpostResponse.assigned(pilot), "release " + key);
                });
                LOG.info("CLIFF generated dispatch complete {}", crew);
                return;
            }
        }
        throw new AssertionError("generated cliff dispatch away=" + away + " returned=" + returned);
    }

    private static BlockPos run(ServerLevel level, Rotation rotation) {
        var id = Reference.id("outpost/v2/cliff/yard_cliff");
        var template = level.getStructureManager().get(id).orElseThrow();
        // The demo command must never place a cliff: it needs a real mountain.
        check(Outposts.CLIFF == 8 && "cliff".equals(Outposts.variantName(8)), "cliff is saved variant 8");
        var size = template.getSize();
        check(size.getX() == 96 && size.getY() == 56 && size.getZ() == 72, "template size " + size);
        int slot = rotation.ordinal();
        var origin = new BlockPos(-4000 + slot * 400, BASE_Y, -4000);
        mountain(level, origin, rotation);
        var settings = new StructurePlaceSettings().setRotation(rotation).setKnownShape(true);
        check(template.placeInWorld(level, origin, origin, settings, level.getRandom(), Block.UPDATE_CLIENTS),
                "place " + rotation);
        var site = OutpostSites.get(level).register(level, origin, rotation, Outposts.CLIFF, true,
                new OutpostProfile(2, slot, OutpostRegion.SNOW, 34, true, java.util.Optional.empty()));
        OutpostScenery.install(level, site);
        geometry(level, site, rotation);
        crew(level, site, rotation);
        return origin;
    }

    private static void rebuild(ServerLevel level, Site site) {
        var post = site.at(30, 19, 41);
        check(level.isPositionEntityTicking(post), "tower chunk not ticking " + site.rotation);
        var guard = level.getEntity(site.homes.entrySet().stream().filter(e -> e.getValue().equals(post))
                .findFirst().orElseThrow().getKey());
        check(guard instanceof Pillager && guard.isAlive(), "missing tower guard " + site.rotation);
        var pad = site.at(14, 12, 41);
        var original = level.getBlockState(pad);
        var custom = site.at(82, 12, 41);
        var foundation = site.at(48, -1, 52);
        check(level.removeBlock(pad, false) && level.removeBlock(foundation, false), "missing base");
        level.setBlock(custom, Blocks.BARREL.defaultBlockState(), Block.UPDATE_CLIENTS);
        for (int x = 30; x <= 34; x++) for (int z = 39; z <= 43; z++)
            level.removeBlock(site.at(x, 18, z), false);
        check(OutpostRepair.get(level).defeated(site) && !OutpostRepair.operational(level, site), "cliff loss");
        var towerBox = new AABB(post.below()).expandTowards(0, .5, 0);
        guard.setPos(post.getBottomCenter());
        LOG.info("CLIFF {} after loss guard {} passenger={} repair box {}", site.rotation, guard.getBoundingBox(),
                guard.isPassenger(), towerBox);
        check(level.getEntities((Entity) null, towerBox, e -> e.isAlive() && (e.isPickable() || e.isVehicle()))
                .contains(guard), "tower guard outside repair box");
        var box = new AABB(pad).expandTowards(0, .5, 0);
        var occupants = level.getEntities((Entity) null, box, e -> e.isAlive() && (e.isPickable() || e.isVehicle()));
        LOG.info("CLIFF {} west pad {} occupants {}", site.rotation, box, occupants);
        var source = level.getServer().createCommandSourceStack().withPosition(site.center.getCenter());
        try {
            check(source.dispatcher().execute("jeg outpost rebuild", source) == 1, "cliff rebuild");
            LOG.info("CLIFF {} restored {} tower {} occupants {}", site.rotation, OutpostRepair.strength(level, site),
                    level.getBlockState(post.below()), level.getEntities((Entity) null, towerBox,
                            e -> e.isAlive() && (e.isPickable() || e.isVehicle())));
            if (!occupants.isEmpty()) {
                check(level.isEmptyBlock(pad), "occupied west pad rebuilt " + site.rotation);
                var clear = site.at(14, 13, 47).getBottomCenter();
                for (var entity : occupants) entity.teleportTo(clear.x, clear.y, clear.z);
            }
            check(OutpostRepair.strength(level, site) == 24 && level.isEmptyBlock(post.below()), "occupied tower post");
            var landing = site.at(29, 19, 42).getBottomCenter();
            guard.teleportTo(landing.x, landing.y, landing.z);
            check(source.dispatcher().execute("jeg outpost rebuild", source) == 1, "vacated tower post");
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            throw new AssertionError(e);
        }
        check(OutpostRepair.strength(level, site) == 25 && OutpostRepair.operational(level, site), "tower restored");
        check(level.getBlockState(pad) == original, "west pad " + site.rotation + " expected " + original
                + " found " + level.getBlockState(pad));
        check(level.getBlockState(custom).is(Blocks.BARREL), "east barrel replaced " + site.rotation);
        check(level.isEmptyBlock(foundation), "below-deck hole filled " + site.rotation);
        LOG.info("CLIFF rebuild {} command, pad, barrel and below-deck hole", site.rotation);
    }

    /** Rock behind z36 and above, open air in front of it; the template must excavate its own halls. */
    private static void mountain(ServerLevel level, BlockPos origin, Rotation rotation) {
        var corners = List.of(origin, origin.offset(new BlockPos(95, 55, 71).rotate(rotation)));
        int minX = Math.min(corners.get(0).getX(), corners.get(1).getX()) - 20, maxX = Math.max(corners.get(0).getX(), corners.get(1).getX()) + 20;
        int minZ = Math.min(corners.get(0).getZ(), corners.get(1).getZ()) - 20, maxZ = Math.max(corners.get(0).getZ(), corners.get(1).getZ()) + 20;
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) level.getChunk(cx, cz);
        for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) for (int y = BASE_Y - 2; y <= BASE_Y + 70; y++)
            level.setBlock(new BlockPos(x, y, z), y < BASE_Y ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        for (int lx = -16; lx <= 111; lx++) for (int lz = -16; lz <= 36; lz++) for (int ly = 0; ly <= 60; ly++)
            level.setBlock(origin.offset(new BlockPos(lx, ly, lz).rotate(rotation)), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
    }

    private static void open(ServerLevel level, Site site, int x0, int x1, int y0, int y1, int z0, int z1, String what) {
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) {
            var p = site.at(x, y, z);
            var state = level.getBlockState(p);
            check(state.getCollisionShape(level, p).isEmpty() && !state.liquid(), what + " blocked at local " + x + "," + y + "," + z
                    + " by " + state.getBlock());
        }
    }

    static void geometry(ServerLevel level, Site site, Rotation rotation) {
        check(site.center.equals(site.at(48, 1, 36)) && site.lamp.equals(site.at(53, 5, 70)), "cliff anchors " + rotation);
        open(level, site, 36, 59, 1, 9, 28, 47, "portal and transition");
        open(level, site, 33, 63, 1, 10, 6, 35, "motor hall");
        open(level, site, 0, 95, 1, 10, 50, 62, "runway strip");
        for (int[] gate : new int[][]{{44, 51}, {12, 19}, {76, 83}}) open(level, site, gate[0], gate[1], 1, 6, 71, 71, "gate");
        // Vertical helicopter shafts to the sky; mi28 and both AH-6 slots.
        for (int[] shaft : new int[][]{{6, 31, 12, 26}, {65, 87, 4, 30}}) open(level, site, shaft[0], shaft[1], 1, 55, shaft[2], shaft[3], "heli shaft");
        // Ground slots: clear footprint and the route south.
        open(level, site, 34, 38, 1, 4, 17, 26, "pickup_a");
        open(level, site, 37, 41, 1, 4, 26, 37, "pickup_a portal");
        open(level, site, 41, 45, 1, 4, 17, 26, "pickup_b");
        open(level, site, 52, 60, 1, 6, 14, 27, "pad_vehicle");
        open(level, site, 47, 51, 1, 4, 7, 27, "truck");
        open(level, site, 33, 35, 1, 3, 29, 31, "sentry");
        // Armed ledges: flak ledges five wide and open above, naval guns with a +-70 degree forward arc.
        for (int[] flak : new int[][]{{4, 15, 40}, {91, 15, 40}, {30, 24, 41}}) open(level, site, flak[0] - 2, flak[0] + 2, flak[1], flak[1] + 8, flak[2] - 2, flak[2] + 2, "flak ledge");
        for (int[] gun : new int[][]{{14, 13, 41}, {82, 13, 41}}) open(level, site, gun[0] - 2, gun[0] + 2, gun[1], gun[1] + 4, gun[2], gun[2] + 8, "mk42 ledge");
        check(level.getBlockState(site.at(43, 1, 70)).is(Blocks.BELL), "bell at (43,1,70) " + rotation);
        check(!level.getBlockState(site.at(53, 5, 70)).isAir() && !level.getBlockState(site.at(53, 5, 69)).isAir(), "lamp and switch");
        check(!level.getBlockState(site.at(30, 0, 45)).isAir(), "tower base");
    }

    /** Guard homes only on the contract posts; no staffing past the eight-post ceiling; stable over a second pass. */
    private static void crew(ServerLevel level, Site site, Rotation rotation) {
        check(OutpostRepair.strength(level, site) == 25 && OutpostRepair.operational(level, site), "cliff command floor");
        Set<BlockPos> allowed = new HashSet<>();
        for (var h : HOMES) allowed.add(site.at(h.getX(), h.getY(), h.getZ()));
        var player = level.players().getFirst();
        var near = site.at(48, 1, 60);
        player.teleportTo(near.getX() + .5, near.getY(), near.getZ() + .5);
        OutpostGuards.staff(level, site);
        List<String> bad = new ArrayList<>();
        for (var e : site.homes.entrySet()) {
            if (!allowed.contains(e.getValue())) bad.add(e.getValue().toShortString());
            check(level.getEntity(e.getKey()) instanceof Pillager g && g.isAlive() && g.isPersistenceRequired(), "guard entity");
        }
        check(bad.isEmpty(), "guard homes off the cliff contract posts " + bad + " " + rotation);
        check(site.staffed && site.homes.size() == 7, "wrong roster size " + site.homes.size());
        var snapshot = Map.copyOf(site.homes);
        site.nextStaffAttempt = 0;
        OutpostGuards.staff(level, site);
        check(site.homes.entrySet().containsAll(snapshot.entrySet()), "second staffing changed homes");
    }

    private static void check(boolean ok, String message) {
        if (!ok) {
            LOG.error("CLIFF failed {}", message);
            throw new AssertionError(message);
        }
    }
}
