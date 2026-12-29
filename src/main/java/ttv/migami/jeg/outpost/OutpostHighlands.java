package ttv.migami.jeg.outpost;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

final class OutpostHighlands {
    private static final Set<Block> BED = Set.of(Blocks.GRAVEL, Blocks.CLAY, Blocks.LIGHT_GRAY_TERRACOTTA,
            Blocks.CYAN_TERRACOTTA, Blocks.COBBLESTONE);
    private static final Set<String> BIOMES = Set.of("terralith:forested_highlands", "terralith:temperate_highlands");
    private final ServerLevel level;
    private final int floor;
    private final Set<BlockPos> original;
    private final boolean enabled;
    private final Map<BlockPos, Boolean> banks = new HashMap<>();
    private final Map<BlockPos, Boolean> rocks = new HashMap<>();

    OutpostHighlands(ServerLevel level, int floor, Set<BlockPos> original) {
        this.level = level;
        this.floor = floor;
        this.original = original;
        enabled = level.dimension().equals(Level.OVERWORLD)
                && level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator;
    }

    private boolean highland(BlockPos p) {
        return enabled && level.hasChunkAt(p)
                && level.getBiome(p).unwrapKey().map(key -> BIOMES.contains(key.identifier().toString())).orElse(false);
    }

    private BlockState read(BlockPos p) {
        return level.hasChunkAt(p) && !original.contains(p) ? level.getBlockState(p) : Blocks.BARRIER.defaultBlockState();
    }

    // Solid beds stay in place. Only the source cells above them may need backfill.
    boolean supports(BlockPos p, BlockState state) {
        if (p.getY() == floor - 1 && state.is(Blocks.DARK_OAK_LOG)
                && state.getValue(BlockStateProperties.AXIS) == Direction.Axis.Y
                && highland(p) && read(p.above()).isAir() && read(p.below()).is(Blocks.DIRT)) {
            // Leave a single flush stump intact under the new floor. Do not make
            // posts projecting into the yard, beams or attached hardware removable.
            for (var dir : Direction.Plane.HORIZONTAL) {
                var side = p.relative(dir);
                var cap = read(side);
                if (!(cap.isAir() || cap.is(Blocks.LEAF_LITTER)) || !read(side.below()).is(Blocks.GRASS_BLOCK))
                    return false;
            }
            return true;
        }
        if (!BED.contains(state.getBlock()) || p.getY() >= floor || p.getY() < floor - 3
                || original.contains(p)) return false;
        var base = p.atY(floor);
        if (original.contains(base)) {
            return p.equals(base.below()) && highland(base) && read(p.below()).is(state.getBlock())
                    && anchored(p) && mixedBed(base);
        }
        return bank(base);
    }

    boolean allows(BlockPos p, BlockState state) {
        if (!enabled || original.contains(p) || state.hasBlockEntity()) return false;
        int y = p.getY() - floor;
        var base = p.atY(floor);
        if (state.is(Blocks.WATER)) {
            if (y < -2 || y > 0) return false;
            for (int i = 1; i <= -y; i++) if (!read(p.above(i)).is(Blocks.WATER)) return false;
            return bank(base);
        }
        if (y < 0 || y > 7 || !state.getFluidState().isEmpty()) return false;
        if (state.is(Blocks.STONE) && (y > 0 || read(p.above()).is(Blocks.STONE))) {
            for (int i = 1; i < y; i++) if (!read(base.above(i)).is(Blocks.STONE)) return false;
            return rocks.computeIfAbsent(base, this::boulder);
        }
        if (y != 0) return false;
        if (state.is(Blocks.STONE_SLAB) || state.is(Blocks.GLOW_LICHEN)) return fringe(p, state);
        if ((state.is(Blocks.STONE) || state.is(Blocks.GRASS_BLOCK)) && read(p.below()).is(Blocks.STONE)
                && highland(p) && read(p.above()).isAir()) {
            // The outer edge of a stone shelf can have just one neighbouring rock
            // at floor height. Look for its buried extent and an exposed edge.
            if (shelf(p)) return true;
            if (state.is(Blocks.STONE)) {
                if (bankSpur(p)) return true;
                for (var dir : Direction.Plane.HORIZONTAL) {
                    if (read(p.relative(dir)).is(Blocks.STONE_SLAB)
                            && pairedSteps(p.relative(dir, 2), dir)) return true;
                }
            }
        }
        if (BED.contains(state.getBlock()) || (state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.STONE))
                && BED.contains(read(p.below()).getBlock())) return bank(p);
        return false;
    }

    // A two-deep rock spur interrupts a buried sediment layer between turf and bank.
    private boolean bankSpur(BlockPos p) {
        var seam = read(p.below(2)).getBlock();
        if (!BED.contains(seam) || seam == Blocks.GRAVEL || seam == Blocks.COBBLESTONE
                || !read(p.below(3)).is(Blocks.STONE)) return false;
        int turf = 0, rock = 0, sediment = 0, buried = 0;
        for (var dir : Direction.Plane.HORIZONTAL) {
            var q = p.relative(dir);
            var cap = read(q);
            boolean continuous = read(q.below()).is(seam) && read(q.below(2)).is(seam);
            if (continuous) buried++;
            if (cap.is(Blocks.GRASS_BLOCK) && (continuous || read(q.below()).is(Blocks.DIRT))) turf++;
            else if (continuous && cap.is(Blocks.STONE) && bank(q)) rock++;
            else if (continuous && cap.is(seam) && bank(q)) sediment++;
            else return false;
        }
        return turf == 2 && rock == 1 && sediment == 1 && buried >= 3;
    }

    boolean borders(BlockPos p) {
        return p.getY() == floor - 1 && BED.contains(read(p).getBlock()) && bank(p.above());
    }

    boolean ledge(BlockPos p) {
        if (!highland(p) || p.getY() != floor || !read(p).is(Blocks.STONE) || !read(p.above()).isAir())
            return false;
        for (int i = 1; i <= 4; i++) if (!read(p.below(i)).is(Blocks.STONE)) return false;
        for (var dir : Direction.Plane.HORIZONTAL) {
            var edge = p.relative(dir);
            if (!read(edge).isAir() || !read(edge.below()).is(Blocks.GRASS_BLOCK)
                    || !read(edge.below(2)).is(Blocks.DIRT)) continue;
            for (var across : new Direction[]{dir.getClockWise(), dir.getCounterClockWise()}) {
                var q = p.relative(across);
                if (read(q).is(Blocks.STONE) && read(q.below()).is(Blocks.STONE)) q = q.relative(across);
                if (dryStep(q) && fringe(q, read(q))) return true;
            }
        }
        return false;
    }

    private boolean shelf(BlockPos p) {
        // Only the connected rock surface can supply this ledge's exposed edges.
        var patch = new ArrayList<BlockPos>();
        var edges = new java.util.HashSet<BlockPos>();
        if (read(p).is(Blocks.STONE)) patch.add(p);
        else {
            for (var dir : Direction.Plane.HORIZONTAL) {
                var q = p.relative(dir);
                if (read(q).is(Blocks.STONE) && read(q.below()).is(Blocks.STONE)) {
                    patch.add(q);
                    break;
                }
            }
        }
        for (int i = 0; i < patch.size(); i++) {
            for (var dir : Direction.Plane.HORIZONTAL) {
                var q = patch.get(i).relative(dir);
                if (Math.abs(q.getX() - p.getX()) > 2 || Math.abs(q.getZ() - p.getZ()) > 2
                        || !read(q.below()).is(Blocks.STONE)) continue;
                var state = read(q);
                if (state.is(Blocks.STONE)) {
                    if (!patch.contains(q)) patch.add(q);
                } else if (state.isAir() || state.is(Blocks.GRASS_BLOCK)) edges.add(q);
            }
        }
        return patch.size() >= 4 && (edges.size() >= 2 || mixedBed(p) && anchored(p));
    }

    private boolean bank(BlockPos p) {
        return banks.computeIfAbsent(p, this::checkBank);
    }

    private boolean checkBank(BlockPos p) {
        if (!highland(p)) return false;
        var cap = read(p);
        var bed = p;
        if (cap.is(Blocks.WATER)) {
            for (int depth = 0; read(bed).is(Blocks.WATER); depth++) {
                if (depth == 3 || !read(bed).getFluidState().isSource()) return false;
                bed = bed.below();
            }
            if (!read(p.above()).getFluidState().isEmpty() || linedPool(p)) return false;
            if (!read(bed).is(Blocks.GRAVEL) && !read(bed).is(Blocks.CLAY)) return false;
            for (var dir : Direction.Plane.HORIZONTAL) {
                var side = p.relative(dir);
                var s = read(side);
                if (s.is(Blocks.WATER) && s.getFluidState().isSource()) continue;
                if (!(BED.contains(s.getBlock()) || s.is(Blocks.STONE)) || !BED.contains(read(side.below()).getBlock()))
                    return false;
            }
        } else if (cap.is(Blocks.GRASS_BLOCK) || cap.is(Blocks.STONE)) {
            bed = p.below();
        }
        var material = read(bed).getBlock();
        if (!BED.contains(material)) return false;
        // At an eroded bank edge the top material may be a single cell over dirt.
        // Require a buried stone base and distinct, deep adjacent sediment columns.
        if (!read(bed.below()).is(material)) {
            if (cap.is(Blocks.WATER) || material == Blocks.COBBLESTONE || material == Blocks.GRAVEL
                    || !read(bed.below()).is(Blocks.DIRT) || !anchored(bed) || !mixedBed(p)) return false;
            var nearby = new java.util.HashSet<Block>();
            int count = 0;
            for (var dir : Direction.Plane.HORIZONTAL) {
                var q = p.relative(dir);
                var other = read(q).getBlock();
                if (BED.contains(other) && read(q.below()).is(other) && read(q.below(2)).is(other)) {
                    nearby.add(other);
                    count++;
                }
            }
            return count >= 3 && nearby.size() >= 2;
        }
        if (cap.is(Blocks.WATER) && !bed.equals(p.below()) && !read(bed.below(2)).is(material)) return false;
        if ((material == Blocks.COBBLESTONE || material == Blocks.GRAVEL) && !read(bed.below(2)).is(material))
            return false;
        if (!anchored(bed)) return false;
        if (!cap.is(Blocks.WATER) && p.equals(bed)) {
            if ((material == Blocks.LIGHT_GRAY_TERRACOTTA || material == Blocks.CYAN_TERRACOTTA)
                    && !read(bed.below(2)).is(material)) {
                // A shallow strip can merge into a much larger band at the surface.
                for (var dir : Direction.Plane.HORIZONTAL) {
                    var side = bed.relative(dir);
                    if (read(side).is(material) && read(side.below()).is(material)
                            && !read(side.below(2)).is(material)) return false;
                }
            }
            if (overlapsPad(bed, material)) return false;
            if (material != Blocks.GRAVEL && paving(bed, material)) return false;
        }
        int neighbors = 0;
        for (var dir : Direction.Plane.HORIZONTAL) {
            var side = p.relative(dir);
            if (BED.contains(read(side.below()).getBlock()) && BED.contains(read(side.below(2)).getBlock())) neighbors++;
        }
        if (material == Blocks.GRAVEL && !cap.is(Blocks.WATER) && read(bed.below(3)).is(Blocks.GRAVEL))
            return !paving(bed, material);
        return (neighbors > 0 || material == Blocks.GRAVEL) && mixedBed(p);
    }

    // Check the rim of the contiguous water rectangle, even if it joins a larger bank.
    private boolean linedPool(BlockPos p) {
        int x0 = p.getX(), x1 = x0, z0 = p.getZ(), z1 = z0;
        while (x0 > p.getX() - 16 && read(new BlockPos(x0 - 1, floor, p.getZ())).is(Blocks.WATER)) x0--;
        while (x1 < p.getX() + 16 && read(new BlockPos(x1 + 1, floor, p.getZ())).is(Blocks.WATER)) x1++;
        while (z0 > p.getZ() - 16 && read(new BlockPos(p.getX(), floor, z0 - 1)).is(Blocks.WATER)) z0--;
        while (z1 < p.getZ() + 16 && read(new BlockPos(p.getX(), floor, z1 + 1)).is(Blocks.WATER)) z1++;
        if (x1 == x0 + 1 && z1 == z0 + 1 && smallPool(new BlockPos(x0, floor, z0))) return true;
        var rim = read(new BlockPos(x0 - 1, floor, p.getZ())).getBlock();
        if (!(rim == Blocks.COBBLESTONE || rim == Blocks.STONE
                || rim == Blocks.CYAN_TERRACOTTA || rim == Blocks.LIGHT_GRAY_TERRACOTTA)) return false;
        for (int x = x0; x <= x1; x++)
            if (!read(new BlockPos(x, floor, z0 - 1)).is(rim) || !read(new BlockPos(x, floor, z1 + 1)).is(rim)) return false;
        for (int z = z0; z <= z1; z++)
            if (!read(new BlockPos(x0 - 1, floor, z)).is(rim) || !read(new BlockPos(x1 + 1, floor, z)).is(rim)) return false;
        return true;
    }

    private boolean smallPool(BlockPos corner) {
        // Any one of the eight side blocks may differ, including the first one read.
        var counts = new HashMap<Block, Integer>();
        for (var q : BlockPos.betweenClosed(corner.offset(-1, 0, -1), corner.offset(2, 0, 2))) {
            int x = q.getX() - corner.getX(), z = q.getZ() - corner.getZ();
            boolean edgeX = x == -1 || x == 2, edgeZ = z == -1 || z == 2;
            if (edgeX && edgeZ) continue;
            var block = read(q).getBlock();
            if (!edgeX && !edgeZ) {
                if (block != Blocks.WATER) return false;
            } else if (!BED.contains(block) && block != Blocks.STONE) return false;
            else if (block != Blocks.GRAVEL) counts.merge(block, 1, Integer::sum);
        }
        return counts.containsValue(7) || counts.containsValue(8);
    }

    // A broad generated band can contain a uniform 3x3 centre. Require it to extend
    // well beyond that square, with a varying fourth layer and an irregular outline.
    private boolean irregularCore(BlockPos p, Block material) {
        if (material != Blocks.COBBLESTONE && material != Blocks.LIGHT_GRAY_TERRACOTTA) return false;
        int rooted = 0, faces = 0, sides = 0;
        boolean uneven = false;
        var under = read(p.below(3)).getBlock();
        for (var q : BlockPos.betweenClosed(p.offset(-2, 0, -2), p.offset(2, 0, 2))) {
            if (!read(q).is(material) || !read(q.below()).is(material) || !read(q.below(2)).is(material)) continue;
            rooted++;
            int dx = q.getX() - p.getX(), dz = q.getZ() - p.getZ();
            if (Math.abs(dx) + Math.abs(dz) >= 2 && (Math.abs(dx) == 2 ^ Math.abs(dz) == 2)) {
                faces++;
                sides |= dx == -2 ? 1 : dx == 2 ? 2 : dz == -2 ? 4 : 8;
            }
            if (!read(q.below(3)).is(under)) uneven = true;
        }
        return rooted >= 16 && rooted < 25 && uneven && faces >= 6 && Integer.bitCount(sides) >= 3
                && buriedBand(p.below(3));
    }

    // A three-layer pad can join a bank at the surface. Require a continuous
    // sediment seam beneath the square, without paving over the stream gravel.
    private boolean buriedBand(BlockPos center) {
        boolean seam = false;
        for (var q : BlockPos.betweenClosed(center.offset(-1, 0, -1), center.offset(1, 0, 1))) {
            var block = read(q).getBlock();
            if (block == Blocks.GRAVEL) return false;
            if (!BED.contains(block)) continue;
            if (q.getX() < center.getX() + 1 && read(q.east()).is(block)
                    || q.getZ() < center.getZ() + 1 && read(q.south()).is(block)) seam = true;
        }
        return seam;
    }

    private boolean mixedBed(BlockPos p) {
        // A single band of paving or a lined pool cannot establish the mixed stream bank.
        int sediment = 0, gravel = 0;
        for (var q : BlockPos.betweenClosed(p.offset(-6, 0, -6), p.offset(6, 0, 6))) {
            var block = read(q).getBlock();
            if (!BED.contains(block) || block == Blocks.COBBLESTONE
                    || !read(q.below()).is(block) || !read(q.below(2)).is(block)) continue;
            if (!highland(q)) continue;
            if (block == Blocks.GRAVEL) gravel++;
            else sediment++;
            if (gravel >= 3 && sediment >= 3) return true;
        }
        return false;
    }

    private boolean overlapsPad(BlockPos p, Block material) {
        // An extension can complete a square whose centre lies on the existing bank.
        int radius = material == Blocks.COBBLESTONE ? 1 : 0;
        for (var center : BlockPos.betweenClosed(p.offset(-radius, 0, -radius), p.offset(radius, 0, radius))) {
            if (squareCenter(center, material) && !irregularCore(center, material)) return true;
        }
        return false;
    }

    private boolean squareCenter(BlockPos p, Block material) {
        for (var q : BlockPos.betweenClosed(p.offset(-1, 0, -1), p.offset(1, 0, 1))) {
            if (!read(q).is(material)) return false;
        }
        return true;
    }

    private boolean touchesSediment(BlockPos p) {
        for (var dir : Direction.Plane.HORIZONTAL) {
            var side = p.relative(dir);
            var block = read(side).getBlock();
            if ((block == Blocks.CLAY || block == Blocks.GRAVEL) && read(side.below()).is(block)) return true;
        }
        return false;
    }

    private boolean paving(BlockPos p, Block material) {
        var patch = new ArrayList<BlockPos>();
        patch.add(p);
        int x0 = p.getX(), x1 = x0, z0 = p.getZ(), z1 = z0;
        for (int i = 0; i < patch.size(); i++) {
            var q = patch.get(i);
            for (var dir : Direction.Plane.HORIZONTAL) {
                var side = q.relative(dir);
                if (!read(side).is(material) || patch.contains(side)) continue;
                if (patch.size() >= 128) return true;
                patch.add(side);
                x0 = Math.min(x0, side.getX());
                x1 = Math.max(x1, side.getX());
                z0 = Math.min(z0, side.getZ());
                z1 = Math.max(z1, side.getZ());
            }
        }
        // Nearby sediment alone cannot establish a detached cobble run or terracotta pad.
        boolean cobbleRun = material == Blocks.COBBLESTONE && patch.size() > 1;
        boolean terracottaPad = (material == Blocks.LIGHT_GRAY_TERRACOTTA || material == Blocks.CYAN_TERRACOTTA)
                && x0 != x1 && z0 != z1;
        if ((cobbleRun || terracottaPad) && patch.stream().noneMatch(this::touchesSediment)) return true;
        if (patch.size() < 3 || patch.size() != (x1 - x0 + 1) * (z1 - z0 + 1)) return false;
        // A narrow seam within the bank has gravel down both sides, below the surface too.
        if (material == Blocks.CYAN_TERRACOTTA && (x0 == x1 || z0 == z1) && patch.size() <= 4) {
            int gravel = 0;
            for (var q : patch) for (var dir : Direction.Plane.HORIZONTAL) {
                var side = q.relative(dir);
                if (read(side).is(Blocks.GRAVEL) && read(side.below()).is(Blocks.GRAVEL)) gravel++;
            }
            return gravel < patch.size() + 1;
        }
        return true;
    }

    private boolean anchored(BlockPos p) {
        for (int depth = 2; depth <= 5; depth++) {
            var s = read(p.below(depth));
            if (s.is(Blocks.STONE) || s.is(Blocks.COAL_ORE) || s.is(Blocks.COPPER_ORE)) return true;
            if (!s.is(Blocks.DIRT) && !BED.contains(s.getBlock())) return false;
        }
        return false;
    }

    private boolean fringe(BlockPos p, BlockState cap) {
        if (!highland(p) || !read(p.above()).isAir()) return false;
        boolean slab = cap.is(Blocks.STONE_SLAB);
        if (slab) {
            if (cap.getValue(BlockStateProperties.SLAB_TYPE) != SlabType.BOTTOM
                    || !read(p.below()).is(Blocks.STONE) || !read(p.below(2)).is(Blocks.STONE)) return false;
        } else if (!cap.getValue(BlockStateProperties.DOWN)
                || !(read(p.below()).is(Blocks.GRASS_BLOCK) || read(p.below()).is(Blocks.STONE))) return false;
        int low = 0, stone = 0;
        for (var dir : Direction.Plane.HORIZONTAL) {
            var side = p.relative(dir);
            var s = read(side);
            if (s.is(Blocks.STONE) && read(side.below()).is(Blocks.STONE)) stone++;
            else if ((s.isAir() || s.is(Blocks.LEAF_LITTER) || !slab && s.is(Blocks.GLOW_LICHEN))
                    && (read(side.below()).is(Blocks.STONE) || read(side.below()).is(Blocks.GRASS_BLOCK))) low++;
            else if (!s.is(Blocks.GRASS_BLOCK) || !read(side.below()).is(Blocks.DIRT)) return false;
        }
        if (!slab) return low > 0;
        if (low == 0 || stone == 0 || !read(p.below(3)).is(Blocks.STONE)) return false;
        for (var dir : Direction.Plane.HORIZONTAL) {
            var side = p.relative(dir);
            if (read(side).is(Blocks.STONE) && read(side.above()).is(Blocks.STONE)
                    && pairedSteps(side, dir)) return true;
        }
        // A solitary ledge step meets turf and exposed rock, away from raised stone.
        if (low < 2 || low + stone == 4) return false;
        int exposed = 0;
        for (var q : BlockPos.betweenClosed(p.offset(-2, 0, -2), p.offset(2, 0, 2))) {
            if ((!q.equals(p) && read(q).hasProperty(BlockStateProperties.SLAB_TYPE)) || read(q.above()).is(Blocks.STONE)) return false;
            if (read(q).isAir() && read(q.below()).is(Blocks.STONE)) exposed++;
        }
        return exposed >= 3;
    }

    // Two steps flank a projecting boulder, with one end against rock and the other over turf.
    private boolean pairedSteps(BlockPos center, Direction across) {
        if (!read(center.above()).is(Blocks.STONE) || !read(center.above(2)).isAir()) return false;
        var a = center.relative(across);
        var b = center.relative(across.getOpposite());
        if (!dryStep(a) || !dryStep(b)) return false;
        var left = a.relative(across);
        var right = b.relative(across.getOpposite());
        if (!(stoneEnd(left) && turfEnd(right) || stoneEnd(right) && turfEnd(left))) return false;
        var front = across.getClockWise();
        if (!read(center.relative(front)).isAir()) front = front.getOpposite();
        for (int i = -1; i <= 1; i++) {
            var step = center.relative(across, i);
            var edge = step.relative(front);
            var cap = read(edge);
            if (!(cap.isAir() || cap.is(Blocks.LEAF_LITTER)) || !read(edge.below()).is(Blocks.STONE)
                    || !read(step.relative(front.getOpposite())).is(Blocks.STONE)) return false;
        }
        for (var q : BlockPos.betweenClosed(center.offset(-3, -1, -3), center.offset(3, 1, 3))) {
            if (!q.equals(a) && !q.equals(b) && read(q).hasProperty(BlockStateProperties.SLAB_TYPE)) return false;
        }
        return rocks.computeIfAbsent(center, this::boulder);
    }

    private boolean dryStep(BlockPos p) {
        var cap = read(p);
        return cap.is(Blocks.STONE_SLAB) && cap.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.BOTTOM
                && cap.getFluidState().isEmpty() && highland(p) && read(p.above()).isAir()
                && read(p.below()).is(Blocks.STONE) && read(p.below(2)).is(Blocks.STONE)
                && read(p.below(3)).is(Blocks.STONE);
    }

    private boolean stoneEnd(BlockPos p) {
        return read(p).is(Blocks.STONE) && read(p.above()).isAir() && read(p.below()).is(Blocks.STONE)
                && read(p.below(2)).is(Blocks.STONE) && highland(p);
    }

    private boolean turfEnd(BlockPos p) {
        return read(p).isAir() && read(p.below()).is(Blocks.GRASS_BLOCK) && read(p.below(2)).is(Blocks.DIRT);
    }

    private boolean boulder(BlockPos base) {
        var patch = new ArrayList<BlockPos>();
        patch.add(base);
        int[] layers = new int[8];
        int peak = 0;
        for (int i = 0; i < patch.size(); i++) {
            var p = patch.get(i);
            if (!highland(p) || !read(p).is(Blocks.STONE) || !read(p.below()).is(Blocks.STONE)) return false;
            int h = 0;
            while (read(p.above(h + 1)).is(Blocks.STONE)) {
                if (++h > 7) return false;
                layers[h]++;
            }
            if (!read(p.above(h + 1)).isAir()) return false;
            peak = Math.max(peak, h);
            for (var dir : Direction.Plane.HORIZONTAL) {
                var side = p.relative(dir);
                for (int y = 1; y <= h; y++) {
                    var neighbor = read(side.above(y));
                    if (neighbor.isAir()) continue;
                    if (!neighbor.is(Blocks.STONE) || !read(side.above()).is(Blocks.STONE)) return false;
                    if (!patch.contains(side)) {
                        if (patch.size() >= 20 || Math.abs(side.getX() - base.getX()) > 4
                                || Math.abs(side.getZ() - base.getZ()) > 4) return false;
                        patch.add(side);
                    }
                }
            }
        }
        if (peak < 5 || layers[peak] != 1 || layers[1] < 9) return false;
        for (int h = 2; h <= peak; h++) if (layers[h] >= layers[h - 1]) return false;
        return true;
    }
}
