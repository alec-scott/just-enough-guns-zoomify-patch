package ttv.migami.jeg.outpost;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.mixin.OutpostRepairTemplateAccessor;
import ttv.migami.jeg.outpost.OutpostSites.Site;

final class OutpostRepairPlan {
    static final int TERRAIN_MARGIN = 24;
    private static final Set<Block> TERRAIN = Set.of(Blocks.DIRT, Blocks.GRASS_BLOCK, Blocks.COARSE_DIRT,
            Blocks.ROOTED_DIRT, Blocks.PODZOL, Blocks.MYCELIUM, Blocks.DIRT_PATH, Blocks.MUD, Blocks.CLAY,
            Blocks.STONE, Blocks.ANDESITE, Blocks.DIORITE, Blocks.GRANITE, Blocks.TUFF, Blocks.DEEPSLATE,
            Blocks.SAND, Blocks.RED_SAND, Blocks.GRAVEL, Blocks.SANDSTONE, Blocks.RED_SANDSTONE,
            Blocks.SNOW_BLOCK, Blocks.TERRACOTTA, Blocks.RED_TERRACOTTA, Blocks.ORANGE_TERRACOTTA,
            Blocks.YELLOW_TERRACOTTA, Blocks.WHITE_TERRACOTTA, Blocks.LIGHT_GRAY_TERRACOTTA, Blocks.BROWN_TERRACOTTA);
    private static final Set<Block> STRUCTURE = Set.of(Blocks.COBBLESTONE, Blocks.MOSSY_COBBLESTONE,
            Blocks.STONE_BRICKS, Blocks.MOSSY_STONE_BRICKS, Blocks.POLISHED_DEEPSLATE, Blocks.POLISHED_DEEPSLATE_SLAB,
            Blocks.POLISHED_DEEPSLATE_WALL, Blocks.DEEPSLATE_TILES, Blocks.DEEPSLATE_TILE_SLAB, Blocks.DEEPSLATE_TILE_STAIRS,
            Blocks.SMOOTH_STONE, Blocks.SMOOTH_STONE_SLAB, Blocks.POLISHED_ANDESITE, Blocks.POLISHED_ANDESITE_STAIRS,
            Blocks.CHISELED_POLISHED_BLACKSTONE, Blocks.POLISHED_BLACKSTONE, Blocks.POLISHED_BLACKSTONE_SLAB,
            Blocks.SPRUCE_LOG, Blocks.SPRUCE_PLANKS, Blocks.SPRUCE_SLAB, Blocks.SPRUCE_STAIRS,
            Blocks.BLACK_CONCRETE, Blocks.BROWN_CONCRETE, Blocks.GRAY_CONCRETE, Blocks.GREEN_CONCRETE,
            Blocks.LIGHT_GRAY_CONCRETE, Blocks.ORANGE_CONCRETE, Blocks.WHITE_CONCRETE, Blocks.YELLOW_CONCRETE,
            Blocks.GREEN_TERRACOTTA, Blocks.GREEN_WOOL, Blocks.BLACK_WOOL, Blocks.GREEN_CARPET, Blocks.BLACK_CARPET,
            Blocks.IRON_BARS, Blocks.IRON_TRAPDOOR, Blocks.IRON_CHAIN, Blocks.LADDER, Blocks.GRAY_STAINED_GLASS_PANE,
            Blocks.CYAN_STAINED_GLASS, Blocks.MUD_BRICKS, Blocks.MUD_BRICK_SLAB, Blocks.MUD_BRICK_WALL, Blocks.PACKED_MUD,
            Blocks.OCHRE_FROGLIGHT, Blocks.SEA_LANTERN, Blocks.REDSTONE_LAMP, Blocks.LANTERN);

    private final int width, depth, height, dx, dz;
    private final BlockState[] blocks;
    private final OutpostRepairPlan battery;
    private boolean core;

    static BlockPos command(int variant) {
        return variant == Outposts.CLIFF ? new BlockPos(32, 18, 41) : new BlockPos(24, 10, 7);
    }

    static Block expected(int variant, int x, int z) {
        if (variant == Outposts.CLIFF) return Blocks.POLISHED_DEEPSLATE;
        return x == 0 && z == 1 ? Blocks.OCHRE_FROGLIGHT : Blocks.SMOOTH_STONE;
    }

    OutpostRepairPlan(ServerLevel level, int variant, int version, CoastalBatteryLayout layout) {
        boolean regional = version > 0;
        boolean cliff = variant == Outposts.CLIFF;
        boolean strip = variant == Outposts.AIRFIELD;
        boolean coast = variant == Outposts.COAST_BATTERY;
        var dimensions = coast ? layout.size() : null;
        width = coast ? dimensions.getX() : cliff ? 96 : strip ? 80 : 48;
        depth = coast ? dimensions.getZ() : cliff ? 72 : width;
        height = coast ? dimensions.getY() : cliff ? 56 : 25;
        dx = strip ? 16 : 0;
        dz = strip ? 32 : 0;
        battery = layout != null && regional && !cliff && !coast
                ? new OutpostRepairPlan(level, Outposts.COAST_BATTERY, version, layout) : null;
        blocks = new BlockState[width * depth * height];
        if (version < 0 || version > OutpostProfile.CURRENT) return;
        var id = coast ? layout.template() : regional ? Outposts.regional(variant, version)
                : Reference.id("outpost/yard_" + Outposts.variantName(variant));
        var template = level.getStructureManager().get(id);
        if (template.isEmpty() || template.get().getSize().getX() != width
                || template.get().getSize().getZ() != depth || template.get().getSize().getY() != height) return;
        var palettes = ((OutpostRepairTemplateAccessor) template.get()).jeg$palettes();
        if (palettes.isEmpty()) return;
        for (var info : palettes.getFirst().blocks()) {
            var p = info.pos();
            var state = info.state();
            if (!inside(p.getX(), p.getY(), p.getZ()) || state.hasBlockEntity()) continue;
            if (regional ? !state.isAir() && !state.is(Blocks.STRUCTURE_VOID) && !state.is(Blocks.JIGSAW)
                    && !state.is(Blocks.STRUCTURE_BLOCK) && state.getFluidState().isEmpty()
                    : STRUCTURE.contains(state.getBlock()) || TERRAIN.contains(state.getBlock()))
                blocks[index(p.getX(), p.getY(), p.getZ())] = state;
        }
        if (coast) return;
        var c = command(variant);
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                var state = blocks[index(c.getX() + x + dx, c.getY(), c.getZ() + z + dz)];
                if (state == null || !state.is(expected(variant, x, z))) return;
            }
        }
        core = true;
    }

    boolean hasCore() { return core; }

    Map<BlockPos, BlockState> blueprint(Site site) {
        var result = new LinkedHashMap<BlockPos, BlockState>();
        append(result, site.origin, site.rotation, site);
        if (battery != null) site.profile.battery().ifPresent(b -> battery.append(result, b.origin(), b.rotation(), null));
        return result;
    }

    private void append(Map<BlockPos, BlockState> result, BlockPos origin, Rotation rotation, Site site) {
        for (int i = 0; i < blocks.length; i++) {
            if (blocks[i] == null) continue;
            var local = new BlockPos(i % width - dx, i / (width * depth), i / width % depth - dz);
            var state = blocks[i];
            if (site != null && site.profile.version() == 3)
                state = BiomeSkin.remap(site, local.getX() + dx, local.getY(), local.getZ() + dz, state);
            result.put(origin.offset(local.rotate(rotation)), state.rotate(rotation));
        }
    }

    private boolean inside(int x, int y, int z) {
        return x >= 0 && z >= 0 && x < width && z < depth && y >= 0 && y < height;
    }

    private int index(int x, int y, int z) {
        return (y * depth + z) * width + x;
    }

    boolean matches(Site site, BlockPos pos, BlockState state) {
        if (battery != null && site.profile.battery().isPresent()) {
            var b = site.profile.battery().get();
            if (battery.matches(b.origin(), b.rotation(), pos, state, false, null)) return true;
        }
        return matches(site.origin, site.rotation, pos, state, site.variant != Outposts.CLIFF, site);
    }

    private boolean matches(BlockPos origin, Rotation rotation, BlockPos pos, BlockState state, boolean terrain, Site site) {
        Rotation inverse = switch (rotation) {
            case CLOCKWISE_90 -> Rotation.COUNTERCLOCKWISE_90;
            case COUNTERCLOCKWISE_90 -> Rotation.CLOCKWISE_90;
            default -> rotation;
        };
        var local = pos.subtract(origin).rotate(inverse);
        int x = local.getX() + dx, z = local.getZ() + dz, y = local.getY();
        if (inside(x, y, z)) {
            var expected = blocks[index(x, y, z)];
            if (expected == null) return false;
            if (site != null && site.profile.version() == 3 && !site.decorPending)
                expected = BiomeSkin.remap(site, x, y, z, expected);
            return expected.is(state.getBlock());
        }
        return terrain && y >= -12 && y <= 6 && x >= -TERRAIN_MARGIN && z >= -TERRAIN_MARGIN
                && x < width + TERRAIN_MARGIN && z < depth + TERRAIN_MARGIN && TERRAIN.contains(state.getBlock());
    }
}
