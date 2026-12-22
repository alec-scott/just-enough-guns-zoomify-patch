package ttv.migami.jeg.outpost;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure.GenerationContext;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import ttv.migami.jeg.Reference;

final class CliffBlend extends StructurePiece {
    private static final StructurePieceType TYPE = (context, tag) -> new CliffBlend(tag);
    private static final int SIDE = CliffTerrain.STRIP;
    private static final int MAX_RAISE = 15;
    private static final int MAX_TRIM = 14;
    private static final Shaft LIGHT = new Shaft(6, 31, 12, 26);
    private static final Shaft HEAVY = new Shaft(65, 87, 4, 30);

    private final BlockPos origin;
    private final Rotation rotation;
    private final int[] shoulder;

    static void register() {
        Registry.register(BuiltInRegistries.STRUCTURE_PIECE, Reference.id("outpost_cliff_blend"), TYPE);
    }

    static CliffBlend plan(GenerationContext context, BlockPos origin, Rotation rotation) {
        var shoulder = new int[10];
        sampleShoulder(context, origin, rotation, LIGHT, shoulder, 0);
        sampleShoulder(context, origin, rotation, HEAVY, shoulder, 5);
        return new CliffBlend(origin, rotation, shoulder);
    }

    private static void sampleShoulder(GenerationContext context, BlockPos origin, Rotation rotation, Shaft shaft,
                                       int[] heights, int start) {
        for (int i = 0; i < 5; i++) {
            int x = shaft.left + (shaft.right - shaft.left) * i / 4;
            var p = CliffTerrain.at(origin, rotation, x, shaft.back - 3);
            heights[start + i] = context.chunkGenerator().getBaseHeight(p.getX(), p.getZ(),
                    Heightmap.Types.WORLD_SURFACE_WG, context.heightAccessor(), context.randomState()) - 1 - origin.getY();
        }
    }

    CliffBlend(BlockPos origin, Rotation rotation, int[] shoulder) {
        super(TYPE, 0, BoundingBox.fromCorners(
                CliffTerrain.at(origin, rotation, -SIDE, 4),
                CliffTerrain.at(origin, rotation, 95 + SIDE, 77).above(55)));
        this.origin = origin;
        this.rotation = rotation;
        this.shoulder = shoulder;
    }

    private CliffBlend(CompoundTag tag) {
        super(TYPE, tag);
        origin = BlockPos.of(tag.getLong("Origin").orElseThrow());
        rotation = Rotation.valueOf(tag.getString("Rotation").orElseThrow());
        shoulder = tag.getIntArray("Shoulder").orElseThrow();
    }

    @Override
    protected void addAdditionalSaveData(StructurePieceSerializationContext context, CompoundTag tag) {
        tag.putLong("Origin", origin.asLong());
        tag.putString("Rotation", rotation.name());
        tag.putIntArray("Shoulder", shoulder);
    }

    @Override
    public boolean isCloseToChunk(ChunkPos chunk, int radius) {
        return radius != Beardifier.BEARD_KERNEL_RADIUS && super.isCloseToChunk(chunk, radius);
    }

    @Override
    public void postProcess(WorldGenLevel level, StructureManager structures, ChunkGenerator generator,
                            RandomSource random, BoundingBox clip, ChunkPos chunk, BlockPos pivot) {
        var inverse = Rotation.values()[(4 - rotation.ordinal()) % 4];
        int y = origin.getY();
        for (int z = Math.max(clip.minZ(), boundingBox.minZ()); z <= Math.min(clip.maxZ(), boundingBox.maxZ()); z++) {
            for (int x = Math.max(clip.minX(), boundingBox.minX()); x <= Math.min(clip.maxX(), boundingBox.maxX()); x++) {
                var base = new BlockPos(x, y, z);
                var local = base.subtract(origin).rotate(inverse);
                int u = local.getX(), v = local.getZ();
                if (LIGHT.contains(u, v) || HEAVY.contains(u, v)) continue;
                int crest = Math.max(crest(LIGHT, 0, u, v), crest(HEAVY, 5, u, v));
                int cut = cut(u, v);
                if (crest < 0 && cut < 0) continue;
                int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1 - y;
                if (crest >= 0) {
                    boolean front = LIGHT.faces(u, v) || HEAVY.faces(u, v);
                    bank(level, clip, base, top, crest, front);
                } else if (cut >= 0 && top > cut) {
                    int outside = Math.max(-u, u - 95);
                    int depth = Math.min(MAX_TRIM, 2 * (SIDE - Math.max(0, outside)));
                    if (depth > 0) trim(level, clip, base, top, Math.max(cut, top - depth));
                }
            }
        }
    }

    private int crest(Shaft shaft, int offset, int x, int z) {
        if (z < shaft.back || z > 36) return -1;
        int sideDistance = Math.max(shaft.left - x, x - shaft.right);
        int frontDistance = z - shaft.front - 1;
        if (sideDistance > 9) return -1;
        double along = Math.clamp((x - shaft.left) * 4.0 / (shaft.right - shaft.left), 0.0, 4.0);
        int i = Math.min(3, (int) along);
        double rim = shoulder[offset + i] + (shoulder[offset + i + 1] - shoulder[offset + i]) * (along - i);
        // Back-rim elevation drives the front shoulder. Lower saddles break up its skyline.
        double rib = 1.8 * Math.sin((x + 2 * offset) * .27) + Math.sin(x * .63 + z * .32);
        double frontFade = 1.55 * Math.max(0, frontDistance);
        double sideFade = .68 * Math.pow(Math.max(0, sideDistance), 1.24);
        double backFade = .28 * Math.max(0, -frontDistance);
        return Math.clamp((int) Math.round(rim - 3 + rib - frontFade - sideFade - backFade), 11, 49);
    }

    private static int cut(int x, int z) {
        if (x >= 36 && x <= 59 && z >= 34 && z <= 36) {
            return 16 + 2 * (36 - z) + Math.floorMod(x / 3, 3);
        }
        int outside = Math.max(-x, x - 95);
        if (outside <= 0 || z < 44 || z > 77) return -1;
        int fromRoad = Math.max(0, Math.max(50 - z, z - 62));
        if (fromRoad == 0) return -1;
        return (int) Math.round(fromRoad * .85 + Math.sin(x * .4));
    }

    private static void bank(WorldGenLevel level, BoundingBox clip, BlockPos base, int surface, int top,
                             boolean front) {
        int bearing = Math.max(top, surface);
        int minimum = 11;
        boolean snow = level.getBlockState(base.above(surface)).is(Blocks.SNOW);
        while (bearing >= minimum && replaceableCover(level.getBlockState(base.above(bearing)))) bearing--;
        if (bearing < minimum) return;
        top = Math.min(top, bearing + MAX_RAISE);
        if (top < bearing + 2 || !clip.isInside(base.above(bearing)) || !clip.isInside(base.above(top))) return;
        var ground = level.getBlockState(base.above(bearing));
        var below = level.getBlockState(base.above(bearing - 1));
        // Both front slabs bear on the covered exits and extend past their gun mounts.
        boolean slab = front && bearing == 18 && ground.is(Blocks.DEEPSLATE_BRICKS);
        boolean onSlab = front && bearing == 19 && below.is(Blocks.DEEPSLATE_BRICKS);
        if (!slab && (!solidNatural(ground) || !onSlab && !solidNatural(below))) return;
        boolean soil = !front && soil(ground);
        var rock = rock(level, base, bearing);
        if (ground.is(Blocks.GRASS_BLOCK)) level.setBlock(base.above(bearing), Blocks.DIRT.defaultBlockState(), 2);
        for (int y = bearing + 1; y <= top; y++) {
            var state = rock;
            if (soil && y > top - 2) state = y == top ? ground : Blocks.DIRT.defaultBlockState();
            if (snow && y == top) state = Blocks.SNOW.defaultBlockState();
            level.setBlock(base.above(y), state, 2);
        }
    }

    private static void trim(WorldGenLevel level, BoundingBox clip, BlockPos base, int from, int top) {
        var surface = level.getBlockState(base.above(from));
        if (!clip.isInside(base.above(from)) || !clip.isInside(base.above(top))
                || !solidNatural(level.getBlockState(base.above(top)))) return;
        for (int y = top + 1; y <= from; y++) {
            var state = level.getBlockState(base.above(y));
            if (!state.isAir() && !solidNatural(state) && !state.is(Blocks.SNOW)) return;
        }
        for (int y = top + 1; y <= from; y++) level.setBlock(base.above(y), Blocks.AIR.defaultBlockState(), 2);
        if (soil(surface) && soil(level.getBlockState(base.above(top - 1)))) {
            level.setBlock(base.above(top), surface, 2);
        } else if (surface.is(Blocks.SNOW)) {
            level.setBlock(base.above(top + 1), surface, 2);
        }
    }

    private static boolean solidNatural(BlockState state) {
        return state.isSolid() && state.getFluidState().isEmpty()
                && (state.is(BlockTags.BASE_STONE_OVERWORLD) || soil(state) || state.is(Blocks.GRAVEL)
                || state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.CALCITE));
    }

    private static boolean soil(BlockState state) {
        return state.is(Blocks.GRASS_BLOCK) || state.is(BlockTags.DIRT);
    }

    private static boolean replaceableCover(BlockState state) {
        return (state.canBeReplaced() || state.is(BlockTags.SMALL_FLOWERS) || state.is(Blocks.WILDFLOWERS))
                && state.getFluidState().isEmpty();
    }

    private static BlockState rock(WorldGenLevel level, BlockPos base, int top) {
        for (int y = top; y >= top - 4; y--) {
            var state = level.getBlockState(base.above(y));
            if (state.is(BlockTags.BASE_STONE_OVERWORLD) || state.is(Blocks.CALCITE)) return state;
        }
        return Blocks.STONE.defaultBlockState();
    }

    private record Shaft(int left, int right, int back, int front) {
        boolean contains(int x, int z) {
            return x >= left && x <= right && z >= back && z <= front;
        }

        boolean faces(int x, int z) {
            return x >= left && x <= right && z > front;
        }
    }
}
