package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.mixin.OutpostRepairTemplateAccessor;
import ttv.migami.jeg.outpost.OutpostSites.Site;

/**
 * Saved (v1) and redesigned (v2) regional yards side by side, regular and rotated: installed template + decor
 * connections against vanilla neighbour shapes, block survival, ladders, workstation access, trim palettes,
 * stability over live ticks, and site/repair state after a save and reopen. Defects are logged with local and
 * world coordinates; the class fails only on v2 defects.
 */
public final class OutpostArchitectureClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final int GROUND = -61;
    private static final Rotation[] ROTATIONS = {Rotation.NONE, Rotation.CLOCKWISE_90};
    private static final Set<Block> STATIONS = Set.of(Blocks.BARREL, Blocks.CHEST, Blocks.TRAPPED_CHEST,
            Blocks.CRAFTING_TABLE, Blocks.SMITHING_TABLE, Blocks.FLETCHING_TABLE, Blocks.CARTOGRAPHY_TABLE,
            Blocks.LOOM, Blocks.STONECUTTER, Blocks.GRINDSTONE, Blocks.ANVIL, Blocks.FURNACE, Blocks.BLAST_FURNACE,
            Blocks.SMOKER, Blocks.BREWING_STAND, Blocks.LECTERN, Blocks.COMPOSTER, Blocks.BELL);

    private record Yard(int variant, int version, Rotation rotation, BlockPos place, BlockPos core, BoundingBox box) {
        String tag() {
            return Outposts.variantName(variant) + " v" + version + " " + rotation;
        }
    }

    private static final List<Yard> YARDS = new ArrayList<>();
    private static final Map<Yard, Map<BlockPos, BlockState>> SNAPSHOT = new HashMap<>();
    private static final Map<String, Integer> V2_DEFECTS = new HashMap<>();
    private static final Map<String, Integer> V1_DEFECTS = new HashMap<>();

    @Override
    public void runTest(ClientGameTestContext context) {
        TestWorldSave save;
        try (var world = context.worldBuilder().create()) {
            save = world.getWorldSave();
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty peaceful");
            server.runCommand("gamerule spawn_mobs false");
            for (int variant = 1; variant <= Outposts.STOCKADE; variant++)
                for (int version = 1; version <= 2; version++)
                    for (int r = 0; r < ROTATIONS.length; r++) {
                        int x = variant * 256, z = version * 256 + r * 128;
                        server.runCommand("forceload add " + (x - 16) + " " + (z - 16) + " " + (x + 96) + " " + (z + 96));
                    }
            server.runOnServer(s -> {
                var level = s.overworld();
                for (int variant = 1; variant <= Outposts.STOCKADE; variant++)
                    for (int version = 1; version <= 2; version++)
                        for (int r = 0; r < ROTATIONS.length; r++) build(level, variant, version, r);
            });
            context.waitTicks(80);
            server.runOnServer(s -> {
                for (var yard : YARDS) live(s.overworld(), yard, "after 80 ticks");
            });
        }
        try (var world = save.open()) {
            world.getServer().runOnServer(s -> {
                var level = s.overworld();
                for (var yard : YARDS) reopened(level, yard);
            });
        }
        LOG.info("ARCH SUMMARY v1 (saved, report only) {}", V1_DEFECTS);
        LOG.info("ARCH SUMMARY v2 (redesigned) {}", V2_DEFECTS);
        if (!V2_DEFECTS.isEmpty()) throw new AssertionError("v2 architecture defects " + V2_DEFECTS);
        LOG.info("ARCH COMPLETE {} yards", YARDS.size());
    }

    private static void build(ServerLevel level, int variant, int version, int r) {
        var rotation = ROTATIONS[r];
        var id = Outposts.regional(variant, version);
        var template = level.getStructureManager().get(id).orElseThrow(() -> new AssertionError("missing " + id));
        var place = new BlockPos(variant * 256 + (rotation == Rotation.NONE ? 0 : 80), GROUND + 1, version * 256 + r * 128);
        var settings = new StructurePlaceSettings().setIgnoreEntities(true).setRotation(rotation);
        var box = template.getBoundingBox(settings, place);
        for (int x = box.minX() - 3; x <= box.maxX() + 3; x++)
            for (int z = box.minZ() - 3; z <= box.maxZ() + 3; z++) {
                level.getChunk(x >> 4, z >> 4);
                level.setBlock(new BlockPos(x, GROUND, z), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                for (int y = GROUND + 1; y <= box.maxY() + 2; y++)
                    level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        check(template.placeInWorld(level, place, place, settings, level.getRandom(), Block.UPDATE_CLIENTS), "place " + id);
        var core = variant == Outposts.AIRFIELD ? place.offset(new BlockPos(16, 0, 32).rotate(rotation)) : place;
        var region = switch (variant) {
            case Outposts.POLAR -> OutpostRegion.SNOW;
            case Outposts.KASBAH -> OutpostRegion.DESERT;
            case Outposts.STOCKADE -> OutpostRegion.SAVANNA;
            case 3 -> OutpostRegion.MOUNTAIN;
            default -> OutpostRegion.PLAINS;
        };
        var profile = new OutpostProfile(version, 0x5eedL * variant + version, region, 2, true, Optional.empty());
        var site = OutpostSites.get(level).register(level, core, rotation, variant, true, profile);
        var yard = new Yard(variant, version, rotation, place, core, box);
        YARDS.add(yard);

        var planned = RegionalScenery.plan(level, site);
        var before = new HashMap<BlockPos, BlockState>();
        for (var cell : planned) {
            var pos = site.at(cell.x(), cell.y(), cell.z());
            before.put(pos, level.getBlockState(pos));
        }
        OutpostScenery.install(level, site);
        check(!site.decorPending, "decor still pending " + yard.tag());

        // Decor cells that did not land, and why (occupied by template, or could not survive).
        int landed = 0, trim = 0;
        Block expectTrim = expectedTrim(variant, version, region);
        for (var cell : planned) {
            var pos = site.at(cell.x(), cell.y(), cell.z());
            var want = cell.state().rotate(rotation);
            var got = level.getBlockState(pos);
            if (got.is(want.getBlock())) {
                landed++;
                if (want.is(expectTrim)) trim++;
            } else {
                var was = before.get(pos);
                String why = was.isAir() || was.is(Blocks.SHORT_GRASS) ? "cannot survive" : "occupied by template " + was;
                LOG.info("ARCH {} decor skipped local={},{},{} world={} want={} got={} ({})", yard.tag(),
                        cell.x(), cell.y(), cell.z(), pos.toShortString(), want.getBlock(), got.getBlock(), why);
            }
        }
        int trimInBox = 0;
        for (var pos : BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ()))
            if (level.getBlockState(pos).is(expectTrim)) trimInBox++;
        LOG.info("ARCH {} placed={} core={} decor planned={} landed={} trim={} landedTrim={} trimInYard={}",
                yard.tag(), place.toShortString(), core.toShortString(), planned.size(), landed,
                expectTrim, trim, trimInBox);

        audit(level, yard, template, "installed");
        var snap = new HashMap<BlockPos, BlockState>();
        for (var pos : BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ()))
            snap.put(pos.immutable(), level.getBlockState(pos));
        SNAPSHOT.put(yard, snap);
    }

    private static Block expectedTrim(int variant, int version, OutpostRegion region) {
        Block regional = region == OutpostRegion.SNOW ? Blocks.RED_CONCRETE : Blocks.ORANGE_CONCRETE;
        if (version != 2) return regional;
        return switch (variant) {
            case 1, Outposts.STOCKADE -> Blocks.GREEN_TERRACOTTA;
            case 2 -> Blocks.WAXED_OXIDIZED_CUT_COPPER;
            case 3 -> Blocks.DARK_OAK_PLANKS;
            case Outposts.AIRFIELD -> Blocks.YELLOW_CONCRETE;
            case Outposts.POLAR -> Blocks.RED_CONCRETE;
            case Outposts.KASBAH -> Blocks.CYAN_GLAZED_TERRACOTTA;
            default -> regional;
        };
    }

    private static void audit(ServerLevel level, Yard yard, net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate template, String when) {
        var fromTemplate = new HashMap<BlockPos, BlockState>();
        for (var info : ((OutpostRepairTemplateAccessor) template).jeg$palettes().getFirst().blocks())
            fromTemplate.put(info.pos(), info.state());
        var b = yard.box();
        for (var mutable : BlockPos.betweenClosed(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ())) {
            var pos = mutable.immutable();
            var state = level.getBlockState(pos);
            if (state.isAir()) continue;
            var local = pos.subtract(yard.place()).rotate(inverse(yard.rotation()));
            var stored = fromTemplate.get(local);
            String source = stored != null && stored.is(state.getBlock()) ? "template" : "decor";
            if (state.getBlock() instanceof CrossCollisionBlock || state.getBlock() instanceof WallBlock) {
                var vanilla = Block.updateFromNeighbourShapes(state, level, pos);
                if (vanilla != state)
                    defect(yard, "connection", source, local, pos, "expected " + vanilla + " observed " + state);
            }
            if (!state.canSurvive(level, pos))
                defect(yard, "survival", source, local, pos, state + " cannot survive");
            if (state.getBlock() instanceof LadderBlock) ladder(level, yard, source, local, pos);
            if (STATIONS.contains(state.getBlock())) station(level, yard, source, local, pos, state);
        }
        LOG.info("ARCH {} audit {} done", yard.tag(), when);
    }

    private static void ladder(ServerLevel level, Yard yard, String source, BlockPos local, BlockPos pos) {
        if (!level.getBlockState(pos.above()).is(Blocks.LADDER)) {
            var top = pos.above();
            boolean exit = clear(level, top) && clear(level, top.above());
            for (var d : Direction.Plane.HORIZONTAL) {
                var side = top.relative(d);
                exit |= clear(level, side) && clear(level, side.above()) && !empty(level, side.below());
            }
            if (!exit) defect(yard, "ladder-top", source, local, pos, "no exit above top rung, above=" + level.getBlockState(top));
        }
        if (!level.getBlockState(pos.below()).is(Blocks.LADDER)) {
            boolean entry = !empty(level, pos.below());
            for (var d : Direction.Plane.HORIZONTAL) {
                var side = pos.relative(d);
                entry |= clear(level, side) && clear(level, side.above()) && !empty(level, side.below());
            }
            if (!entry) defect(yard, "ladder-bottom", source, local, pos, "bottom rung hangs, below=" + level.getBlockState(pos.below()));
        }
    }

    private static void station(ServerLevel level, Yard yard, String source, BlockPos local, BlockPos pos, BlockState state) {
        boolean reach = false;
        for (var d : Direction.Plane.HORIZONTAL) {
            for (int dy = -1; dy <= 0; dy++) {
                var feet = pos.relative(d).above(dy);
                if (clear(level, feet) && clear(level, feet.above())
                        && (!empty(level, feet.below()) || level.getBlockState(feet).is(Blocks.LADDER))) reach = true;
            }
        }
        var top = pos.above();
        if (clear(level, top) && clear(level, top.above())) reach = true;
        if (!reach) defect(yard, "access", source, local, pos, state.getBlock() + " has no standing cell beside it");
        if (state.getBlock() instanceof ChestBlock && level.getBlockState(top).isRedstoneConductor(level, top))
            defect(yard, "access", source, local, pos, "chest lid blocked by " + level.getBlockState(top));
    }

    private static boolean clear(ServerLevel level, BlockPos pos) {
        var s = level.getBlockState(pos);
        return s.getCollisionShape(level, pos).isEmpty() && s.getFluidState().isEmpty();
    }

    private static boolean empty(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
    }

    private static void live(ServerLevel level, Yard yard, String when) {
        var snap = SNAPSHOT.get(yard);
        int changed = 0;
        for (var e : snap.entrySet()) {
            var now = level.getBlockState(e.getKey());
            var was = e.getValue();
            // Vanilla ticking, not architecture: grass under cover, sunlight sensors, copper weathering.
            boolean ambient = was.is(Blocks.GRASS_BLOCK) && now.is(Blocks.DIRT)
                    || was.getBlock() == now.getBlock() && was.is(Blocks.DAYLIGHT_DETECTOR)
                    || was.getBlock() instanceof net.minecraft.world.level.block.WeatheringCopper;
            if (now != was && !ambient) {
                var local = e.getKey().subtract(yard.place()).rotate(inverse(yard.rotation()));
                defect(yard, "changed " + when, "live", local, e.getKey(), e.getValue() + " -> " + now);
                if (++changed > 20) break;
            }
        }
    }

    private static void reopened(ServerLevel level, Yard yard) {
        var b = yard.box();
        for (int x = b.minX() >> 4; x <= b.maxX() >> 4; x++)
            for (int z = b.minZ() >> 4; z <= b.maxZ() >> 4; z++) level.getChunk(x, z);
        var site = OutpostSites.get(level).all.get(yard.core());
        check(site != null, "site lost on reopen " + yard.tag());
        check(site.variant == yard.variant() && site.rotation == yard.rotation() && site.profile.version() == yard.version()
                && !site.decorPending, "site state on reopen " + yard.tag() + " pending=" + site.decorPending);
        var plan = OutpostRepair.get(level).plan(level, site);
        int strength = OutpostRepair.strength(level, site);
        boolean operational = OutpostRepair.operational(level, site);
        LOG.info("ARCH {} reopen core={} hasCore={} strength={}/25 operational={} status='{}'", yard.tag(),
                yard.core().toShortString(), plan.hasCore(), strength, operational, OutpostGuards.status(level, site));
        if (!plan.hasCore() || strength != 25)
            defect(yard, "repair-marker", "reopen", BlockPos.ZERO, yard.core(),
                    "hasCore=" + plan.hasCore() + " strength=" + strength + " operational=" + operational);
        live(level, yard, "after reopen");
        audit(level, yard, level.getStructureManager().get(Outposts.regional(yard.variant(), yard.version())).orElseThrow(), "reopened");
    }

    private static Rotation inverse(Rotation r) {
        return switch (r) {
            case CLOCKWISE_90 -> Rotation.COUNTERCLOCKWISE_90;
            case COUNTERCLOCKWISE_90 -> Rotation.CLOCKWISE_90;
            default -> r;
        };
    }

    private static void defect(Yard yard, String kind, String source, BlockPos local, BlockPos world, String detail) {
        var tally = yard.version() == 2 ? V2_DEFECTS : V1_DEFECTS;
        String key = yard.tag() + " " + kind + "/" + source;
        int n = tally.merge(key, 1, Integer::sum);
        if (n <= 25) LOG.warn("ARCH DEFECT {} {}/{} local={},{},{} world={} {}", yard.tag(), kind, source,
                local.getX(), local.getY(), local.getZ(), world.toShortString(), detail);
    }

    private static void check(boolean ok, String message) {
        if (!ok) {
            LOG.error("ARCH failed {}", message);
            throw new AssertionError(message);
        }
    }
}
