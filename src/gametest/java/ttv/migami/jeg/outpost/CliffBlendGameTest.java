package ttv.migami.jeg.outpost;

import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;

public final class CliffBlendGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            world.getServer().runOnServer(server -> checkRotations(server.overworld()));
        }
    }

    private static void checkRotations(ServerLevel level) {
        Map<BlockPos, BlockState> expected = null;
        for (var rotation : Rotation.values()) {
            var result = run(level, rotation);
            if (expected == null) expected = result;
            else check(expected.equals(result), "rotation changed terrain at " + rotation);
        }
    }

    private static Map<BlockPos, BlockState> run(ServerLevel server, Rotation rotation) {
        var origin = new BlockPos(-37, 120, 25);
        int[] shoulder = new int[10];
        Arrays.fill(shoulder, 37);
        var piece = new CliffBlend(origin, rotation, shoulder);
        var structure = server.registryAccess().lookupOrThrow(Registries.STRUCTURE)
                .getOrThrow(BuiltinStructures.PILLAGER_OUTPOST).value();
        var start = new StructureStart(structure, ChunkPos.containing(origin), 0, new PiecesContainer(List.of(piece)));
        var codec = StructurePieceSerializationContext.fromLevel(server);
        var copy = StructureStart.loadStaticStart(codec, start.createTag(codec, start.getChunkPos()), server.getSeed());
        check(copy != null && copy.getPieces().size() == 1 && copy.getPieces().getFirst() instanceof CliffBlend,
                "lost registered blend on reload");
        var blend = (CliffBlend) copy.getPieces().getFirst();
        check(piece.createTag(codec).equals(blend.createTag(codec)), "changed blend parameters on reload");
        var footprint = BoundingBox.fromCorners(CliffTerrain.at(origin, rotation, -16, 0),
                CliffTerrain.at(origin, rotation, 111, 87).above(55));
        var bounds = blend.getBoundingBox();
        check(footprint.isInside(new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ()))
                && footprint.isInside(new BlockPos(bounds.maxX(), bounds.maxY(), bounds.maxZ())),
                "blend expanded the stream veto footprint");

        var terrain = new Fixture(origin, rotation);
        var level = terrain.level();
        for (int cx = bounds.minX() >> 4; cx <= bounds.maxX() >> 4; cx++) {
            for (int cz = bounds.minZ() >> 4; cz <= bounds.maxZ() >> 4; cz++) {
                var chunk = new ChunkPos(cx, cz);
                terrain.clip = new BoundingBox(chunk.getMinBlockX(), -64, chunk.getMinBlockZ(),
                        chunk.getMaxBlockX(), 319, chunk.getMaxBlockZ());
                blend.postProcess(level, null, null, null, terrain.clip, chunk, origin);
            }
        }

        terrain.air(6, 1, 12, 31, 66, 26);
        terrain.air(65, 1, 4, 87, 66, 30);
        terrain.air(-16, 1, 50, 111, 16, 62);
        terrain.air(36, 1, 37, 59, 9, 47);
        terrain.air(12, 1, 70, 19, 6, 87);
        terrain.air(44, 1, 70, 51, 6, 87);
        terrain.air(76, 1, 70, 83, 6, 87);
        terrain.air(0, 13, 41, 95, 16, 71);
        check(terrain.at(12, 25, 27).is(Blocks.ANDESITE), "light screen missing");
        check(terrain.at(8, 25, 27).is(Blocks.STONE) && terrain.at(8, 20, 27).is(Blocks.DIRT),
                "light screen skipped a grass-covered shoulder");
        check(terrain.at(65, 25, 31).is(Blocks.STONE) && terrain.at(65, 21, 31).is(Blocks.DIRT),
                "heavy screen skipped a grass-covered slab");
        check(terrain.at(76, 25, 31).is(Blocks.ANDESITE), "heavy screen missing");
        check(terrain.at(82, 25, 31).is(Blocks.STONE), "heavy blast slab screen missing");
        check(terrain.at(71, 25, 31).is(Blocks.STONE), "inner heavy slab edge left exposed");
        check(terrain.at(72, 19, 31).isAir(), "slab light covered");
        check(terrain.at(13, 15, 27).isAir(), "bank built across a cave");
        check(terrain.at(14, 25, 27).is(Blocks.ANDESITE), "vegetation interrupted the light screen");
        check(terrain.at(-15, 18, 46).is(Blocks.ANDESITE) && terrain.at(-15, 19, 46).isAir(),
                "side trim did not taper");
        check(terrain.at(-16, 20, 46).is(Blocks.ANDESITE), "trim reached the outer boundary");
        terrain.writes.forEach((p, state) -> {
            if (!state.isAir()) check(terrain.at(p.getX(), p.getY() - 1, p.getZ()).isSolid(),
                    "unsupported block at " + p);
        });
        return terrain.writes;
    }

    private static void check(boolean condition, String failure) {
        if (!condition) throw new AssertionError(failure);
    }

    private static final class Fixture {
        private final BlockPos origin;
        private final Rotation inverse;
        private final Map<BlockPos, BlockState> writes = new HashMap<>();
        private BoundingBox clip;

        Fixture(BlockPos origin, Rotation rotation) {
            this.origin = origin;
            inverse = Rotation.values()[(4 - rotation.ordinal()) % 4];
        }

        WorldGenLevel level() {
            return (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                    new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                        case "getHeight" -> {
                            check(args[0] == Heightmap.Types.WORLD_SURFACE, "surface must include the newly placed template");
                            var p = local(new BlockPos((int) args[1], origin.getY(), (int) args[2]));
                            int surface = p.getX() == 71 && p.getZ() == 31 ? 21 : surface(p.getX(), p.getZ());
                            yield origin.getY() + surface + 1;
                        }
                        case "getBlockState" -> {
                            var p = local((BlockPos) args[0]);
                            yield at(p.getX(), p.getY(), p.getZ());
                        }
                        case "setBlock" -> {
                            var p = (BlockPos) args[0];
                            check(clip.isInside(p), "write outside the chunk clip at " + p);
                            writes.put(local(p), (BlockState) args[1]);
                            yield true;
                        }
                        default -> throw new AssertionError(method);
                    });
        }

        private BlockPos local(BlockPos p) {
            return p.subtract(origin).rotate(inverse);
        }

        private static int surface(int x, int z) {
            if (x == 8 && z == 27) return 20;
            if (x == 65 && z == 31) return 21;
            if (z == 27 && (x == 12 || x == 13) || x == 76 && z == 31) return 14;
            if (x == 14 && z == 27) return 15;
            if ((x == 71 || x == 72 || x == 82) && z == 31) return 18;
            if (z == 46 && x >= -16 && x <= -14) return 20;
            return 0;
        }

        BlockState at(int x, int y, int z) {
            var edited = writes.get(new BlockPos(x, y, z));
            if (edited != null) return edited;
            if ((x == 8 && z == 27 || x == 65 && z == 31) && y <= surface(x, z)) {
                int depth = surface(x, z) - y;
                if (depth == 0) return Blocks.GRASS_BLOCK.defaultBlockState();
                if (depth <= 2) return Blocks.DIRT.defaultBlockState();
                return x == 8 ? Blocks.STONE.defaultBlockState() : Blocks.DEEPSLATE_BRICKS.defaultBlockState();
            }
            if (x == 14 && y == 15 && z == 27) return Blocks.SHORT_GRASS.defaultBlockState();
            if (z == 31 && y == 18 && (x == 71 || x == 82)) return Blocks.DEEPSLATE_BRICKS.defaultBlockState();
            if (x == 72 && z == 31 && y == 18) return Blocks.SEA_LANTERN.defaultBlockState();
            if (z == 31 && y < 18 && y >= 13 && (x == 71 || x == 82)) return Blocks.AIR.defaultBlockState();
            if (y > surface(x, z) || x == 13 && y == 13 && z == 27) return Blocks.AIR.defaultBlockState();
            return Blocks.ANDESITE.defaultBlockState();
        }

        void air(int x1, int y1, int z1, int x2, int y2, int z2) {
            for (int x = x1; x <= x2; x++)
                for (int z = z1; z <= z2; z++)
                    for (int y = y1; y <= y2; y++)
                        check(at(x, y, z).isAir(), "obstruction at " + x + ", " + y + ", " + z);
        }
    }
}
