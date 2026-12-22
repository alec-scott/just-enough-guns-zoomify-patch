package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import ttv.migami.jeg.outpost.OutpostDecor.Cell;
import ttv.migami.jeg.outpost.OutpostSites.Site;

final class RegionalScenery {
    private RegionalScenery() {}

    static List<Cell> plan(ServerLevel level, Site site) {
        var profile = site.profile;
        int base = switch (site.variant) {
            case 2 -> 2;
            case 3, Outposts.AIRFIELD -> 3;
            default -> 1;
        };
        var cells = new ArrayList<>(OutpostDecor.plan(profile.region(), base));
        Block fabric = switch (profile.region()) {
            case SNOW -> Blocks.WHITE_CONCRETE;
            case DESERT -> Blocks.SMOOTH_SANDSTONE;
            case BADLANDS -> Blocks.RED_TERRACOTTA;
            case SAVANNA -> Blocks.ACACIA_PLANKS;
            case CHERRY -> Blocks.CHERRY_PLANKS;
            case MEADOW -> Blocks.LIGHT_GRAY_WOOL;
            case MOUNTAIN -> Blocks.STONE_BRICKS;
            case JUNGLE -> Blocks.MOSS_BLOCK;
            case TAIGA -> Blocks.SPRUCE_PLANKS;
            default -> Blocks.GREEN_WOOL;
        };
        Block trim = rooftopTrim(profile, site.variant);
        int west = profile.pick(0x7369676e616cL, 3);
        int east = (west + 1 + profile.pick(0x7368656c746572L, 2)) % 3;
        if (profile.version() == 3 && site.variant == Outposts.AIRFIELD && west != 0 && east != 0) west = 0;
        if (intact(level, site, 14)) landmark(cells, 14, west, fabric, trim, site);
        if (intact(level, site, 33)) landmark(cells, 33, east, fabric, trim, site);
        if (profile.version() == 3 && (site.variant == 2 || site.variant == 3 || site.variant == Outposts.KASBAH)
                && OutpostDefences.mounts(site).stream().anyMatch(m -> m.key().equals("flak_roof_east"))) {
            switch (site.variant) {
                case 2 -> eastGunRim(cells, Blocks.POLISHED_DEEPSLATE, Blocks.DEEPSLATE_TILES,
                        Blocks.WAXED_EXPOSED_CUT_COPPER_SLAB, Blocks.ORANGE_TERRACOTTA);
                case 3 -> eastGunRim(cells, Blocks.STONE_BRICKS, Blocks.CHISELED_STONE_BRICKS,
                        Blocks.STONE_BRICK_SLAB, Blocks.POLISHED_ANDESITE);
                case Outposts.KASBAH -> eastGunRim(cells, Blocks.SMOOTH_SANDSTONE, Blocks.CHISELED_SANDSTONE,
                        Blocks.CUT_SANDSTONE_SLAB, Blocks.CYAN_TERRACOTTA);
            }
        }
        return cells;
    }

    private static void eastGunRim(List<Cell> cells, Block skirt, Block cheek, Block cap, Block stripe) {
        // Mirror the forward half of the west tub. The rear plates and ladder landing stay clear.
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = 0; dz <= 4; dz++) {
                int side = Math.abs(dx);
                int distance = side + dz;
                if (distance > 6 || (Math.max(side, dz) != 4 && distance != 6)) continue;
                boolean corner = distance == 6;
                add(cells, 40 + dx, 8, 41 + dz, corner ? skirt : cheek);
                add(cells, 40 + dx, 9, 41 + dz, corner ? cheek : side == 4 && dz == 1 ? stripe : cap);
            }
        }
    }

    private static Block rooftopTrim(OutpostProfile profile, int variant) {
        if (profile.battery().isPresent()) return Blocks.CYAN_CONCRETE;
        Block regional = profile.region() == OutpostRegion.SNOW ? Blocks.RED_CONCRETE : Blocks.ORANGE_CONCRETE;
        if (profile.version() < 2) return regional;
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

    private static boolean intact(ServerLevel level, Site site, int center) {
        for (int x = center - 2; x <= center + 2; x++) {
            for (int z = 37; z <= 40; z++) {
                var pos = site.at(x, 8, z);
                if (!level.getBlockState(pos).isCollisionShapeFullBlock(level, pos)) return false;
                for (int y = 1; y <= 8; y++) {
                    if (!level.isEmptyBlock(pos.above(y))) return false;
                }
            }
        }
        return true;
    }

    // Only the rear four rows are behind both gun lines. Keep the side landings open.
    private static void landmark(List<Cell> cells, int x, int type, Block fabric, Block trim, Site site) {
        Block cloth = switch (site.variant) {
            case 1 -> Blocks.GREEN_WOOL;
            case 2 -> Blocks.CYAN_WOOL;
            case Outposts.AIRFIELD -> Blocks.YELLOW_WOOL;
            case Outposts.POLAR -> Blocks.RED_WOOL;
            case Outposts.STOCKADE -> Blocks.BROWN_WOOL;
            default -> null;
        };
        if (type == 0 && site.variant == 3) {
            mountainBeacon(cells, x);
        } else if (type == 0 && site.profile.version() == 3 && cloth != null) {
            flag(cells, x, trim, cloth);
        } else if (type == 0) {
            for (int y = 9; y <= 15; y++) {
                add(cells, x - 2, y, 38, y % 2 == 0 ? trim : Blocks.POLISHED_DEEPSLATE);
            }
            for (int dx = -1; dx <= 2; dx++) {
                add(cells, x + dx, 14, 38, dx % 2 == 0 ? Blocks.WHITE_WOOL : trim);
            }
            add(cells, x - 2, 16, 38, Blocks.SEA_LANTERN);
        } else if (type == 1) {
            for (int dx : new int[]{-2, 2}) {
                for (int z : new int[]{37, 40}) {
                    for (int y = 9; y <= 11; y++) add(cells, x + dx, y, z, Blocks.DARK_OAK_PLANKS);
                }
            }
            for (int dx = -2; dx <= 2; dx++) {
                for (int z = 37; z <= 40; z++) {
                    add(cells, x + dx, 12, z, dx == 0 ? trim : fabric);
                }
            }
            add(cells, x, 11, 39, Blocks.SEA_LANTERN);
        } else {
            for (int y = 9; y <= 12; y++) {
                int radius = y == 12 ? 0 : 1;
                for (int dx = -radius; dx <= radius; dx++) {
                    for (int dz = -radius; dz <= radius; dz++) {
                        add(cells, x + dx, y, 38 + dz, y == 9 ? fabric
                                : y == 10 && dx == 0 && dz == 1 ? Blocks.SEA_LANTERN : Blocks.WHITE_CONCRETE);
                    }
                }
            }
        }
    }

    private static void flag(List<Cell> cells, int x, Block trim, Block cloth) {
        add(cells, x - 2, 9, 38, trim);
        for (int y = 10; y <= 15; y++) add(cells, x - 2, y, 38, Blocks.DARK_OAK_FENCE);
        add(cells, x - 2, 16, 38, Blocks.LANTERN);

        // A white chevron through both faces, with the free edge folded down one block.
        for (int y = 13; y <= 15; y++) {
            add(cells, x - 1, y, 38, cloth);
            add(cells, x, y, 38, y == 14 ? cloth : Blocks.WHITE_WOOL);
            add(cells, x + 1, y, 38, y == 14 ? Blocks.WHITE_WOOL : cloth);
            add(cells, x + 2, y - 1, 38, cloth);
        }
    }

    private static void mountainBeacon(List<Cell> cells, int x) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int z = 37; z <= 39; z++) {
                add(cells, x + dx, 9, z, Blocks.STONE_BRICKS);
                add(cells, x + dx, 13, z, Blocks.DARK_OAK_PLANKS);
            }
        }
        add(cells, x, 10, 38, Blocks.CHISELED_STONE_BRICKS);
        add(cells, x, 11, 38, Blocks.SEA_LANTERN);
        for (int dx : new int[]{-1, 1}) {
            for (int z : new int[]{37, 39}) {
                for (int y = 10; y <= 12; y++) add(cells, x + dx, y, z, Blocks.DARK_OAK_LOG);
            }
        }
        for (int z = 37; z <= 39; z++) add(cells, x, 14, z, Blocks.DEEPSLATE_TILES);
    }

    private static void add(List<Cell> cells, int x, int y, int z, Block block) {
        cells.add(new Cell(x, y, z, block.defaultBlockState()));
    }
}
