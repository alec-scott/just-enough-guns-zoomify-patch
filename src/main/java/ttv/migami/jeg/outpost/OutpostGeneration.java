package ttv.migami.jeg.outpost;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.IntFunction;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.QuartPos;
import net.minecraft.core.Registry;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure.GenerationContext;
import net.minecraft.world.level.levelgen.structure.Structure.GenerationStub;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import ttv.migami.jeg.Reference;

public final class OutpostGeneration {
    public interface Marker {
        boolean jeg$isIntentionalVanilla();
        void jeg$markIntentionalVanilla();
        boolean jeg$clearPorts();
        void jeg$markPorts();
    }

    private OutpostGeneration() {}

    private static final Identifier YARDS = Identifier.withDefaultNamespace("pillager_outpost/jeg_yards");
    private static final StructurePieceType FOUNDATION = (context, tag) -> new Foundation(tag);
    private static final StructurePieceType SEAWALL = (context, tag) -> new Seawall(tag);

    static void register() {
        Registry.register(BuiltInRegistries.STRUCTURE_PIECE, Reference.id("outpost_foundation"), FOUNDATION);
        CliffBlend.register();
        Registry.register(BuiltInRegistries.STRUCTURE_PIECE, Reference.id("outpost_seawall"), SEAWALL);
    }

    static int supportDepth(IntFunction<BlockState> below) {
        for (int depth = 0; depth <= OutpostTerrain.MAX_FILL; depth++) {
            var contact = below.apply(depth + 1);
            if (!contact.getFluidState().isEmpty()) return -1;
            if (!contact.isAir()) return contact.isSolid() ? depth : -1;
        }
        return -1;
    }

    static boolean bearing(int x, int z) {
        if (x < 0 || x >= 96 || z < 3 || z >= 72) return false;
        if (z <= 4) return x >= 64 && x <= 88;
        if (z <= 10) return x >= 32 && x <= 88;
        if (z <= 27) return x >= 5 && x <= 88;
        if (z == 28) return x >= 11 && x <= 88;
        if (z <= 35) return x >= 7 && x <= 89;
        if (z == 36) return x >= 1 && x <= 21 || x >= 32 && x <= 94;
        return true;
    }

    public interface Decoration {
        boolean jeg$protectCliff(BlockPos pos, boolean pool);
        boolean jeg$blocksTrunk(BlockPos base, int height, int width);
    }

    public record CliffArea(BoundingBox deck, BlockPos origin, Rotation rotation) {
        boolean protectedCell(WorldGenRegion region, BlockPos pos, boolean pool) {
            int y = pos.getY() - deck.minY();
            if (pool ? y > 0 || y < -OutpostTerrain.MAX_FILL - 1 : y < 1 || y > 55) return false;
            var local = local(pos);
            int x = local.getX(), z = local.getZ();
            if (!pool) return x >= 6 && x <= 31 && z >= 12 && z <= 26 || x >= 65 && x <= 87 && z >= 4 && z <= 30;
            if (!bearing(x, z)) return false;
            var state = region.getBlockState(pos);
            if (!state.isSolid() || !state.getFluidState().isEmpty()) return false;
            for (int dy = 1; dy < -y; dy++) if (!region.isEmptyBlock(pos.above(dy))) return false;
            return true;
        }

        BlockPos local(BlockPos pos) {
            return pos.subtract(origin).rotate(switch (rotation) {
                case CLOCKWISE_90 -> Rotation.COUNTERCLOCKWISE_90;
                case COUNTERCLOCKWISE_90 -> Rotation.CLOCKWISE_90;
                default -> rotation;
            });
        }
    }

    private static PoolElementStructurePiece casemates(StructureStart start) {
        if (start.isValid() && start.getPieces().size() >= 2
                && start.getPieces().get(1) instanceof PoolElementStructurePiece battery
                && battery.getElement() instanceof SinglePoolElement element
                && CoastalBatteryLayout.CASEMATES.template().equals(element.getTemplateLocation())) return battery;
        return null;
    }

    public static void markPorts(StructureStart start) {
        if (casemates(start) != null) ((Marker)(Object) start).jeg$markPorts();
    }

    record PortArea(BlockPos origin, Rotation rotation) {
        boolean contains(BlockPos pos) {
            return intersects(pos, 1);
        }

        boolean intersects(BlockPos pos, int height) {
            int y = pos.getY() - origin.getY();
            if (y + height <= 2 || y > 6) return false;
            var local = pos.subtract(origin).rotate(switch (rotation) {
                case CLOCKWISE_90 -> Rotation.COUNTERCLOCKWISE_90;
                case COUNTERCLOCKWISE_90 -> Rotation.CLOCKWISE_90;
                default -> rotation;
            });
            int z = local.getZ();
            if (z < 16 || z > 31) return false;
            // The resting and depressed rays cross the first chunk of shoreline beyond the ports.
            int reach = (int) Math.floor(0.5 + (z - 9.5) * Math.tan(Math.toRadians(8)));
            for (var mount : CoastalBatteryLayout.CASEMATES.mounts())
                if (Math.abs(local.getX() - mount.position().getX()) <= reach) return true;
            return false;
        }
    }

    public static final class DecorationAreas {
        private List<PortArea> ports;

        public boolean protectsPort(WorldGenRegion region, ChunkStep step, BlockPos pos) {
            if (ports == null) ports = findPorts(region, step);
            for (var area : ports) if (area.contains(pos)) return true;
            return false;
        }

        public boolean blocksTrunk(WorldGenRegion region, ChunkStep step, BlockPos base, int height, int width) {
            if (ports == null) ports = findPorts(region, step);
            for (var area : ports) {
                for (int x = 0; x < width; x++)
                    for (int z = 0; z < width; z++)
                        if (area.intersects(base.offset(x, 0, z), height)) return true;
            }
            return false;
        }

        private static List<PortArea> findPorts(WorldGenRegion region, ChunkStep step) {
            var registries = region.registryAccess();
            var outpost = registries.lookupOrThrow(Registries.STRUCTURE).getValue(BuiltinStructures.PILLAGER_OUTPOST);
            if (outpost == null || registries.lookupOrThrow(Registries.TEMPLATE_POOL).getValue(YARDS) == null)
                return List.of();
            // References stop at the bunker face. An adjacent feature can write beyond it before
            // the bunker places. Inspect only the immutable start dependencies once per feature region.
            int radius = step.directDependencies().getRadiusOf(ChunkStatus.STRUCTURE_STARTS);
            var center = region.getCenter();
            var areas = new ArrayList<PortArea>();
            for (int x = center.x() - radius; x <= center.x() + radius; x++) {
                for (int z = center.z() - radius; z <= center.z() + radius; z++) {
                    var owner = region.getChunk(x, z, ChunkStatus.STRUCTURE_STARTS, false);
                    if (owner == null) continue;
                    var start = owner.getStartForStructure(outpost);
                    if (start == null || !((Marker)(Object) start).jeg$clearPorts()) continue;
                    var piece = casemates(start);
                    if (piece != null) areas.add(new PortArea(piece.getPosition(), piece.getRotation()));
                }
            }
            return areas.isEmpty() ? List.of() : areas;
        }

        private final it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<List<CliffArea>> chunks =
                new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();

        public boolean protects(WorldGenRegion region, ChunkStep step, BlockPos pos, boolean pool) {
            int cx = pos.getX() >> 4, cz = pos.getZ() >> 4;
            long key = ChunkPos.pack(cx, cz);
            var areas = chunks.get(key);
            if (areas == null) {
                if (region.getCenter().getChessboardDistance(cx, cz) > step.blockStateWriteRadius()) return false;
                areas = find(region, step, cx, cz);
                chunks.put(key, areas);
            }
            for (var area : areas) if (area.protectedCell(region, pos, pool)) return true;
            return false;
        }

        private static List<CliffArea> find(WorldGenRegion region, ChunkStep step, int cx, int cz) {
            var chunk = region.getChunk(cx, cz, ChunkStatus.STRUCTURE_REFERENCES, false);
            if (chunk.getAllReferences().isEmpty()) return List.of();
            var registries = region.registryAccess();
            var outpost = registries.lookupOrThrow(Registries.STRUCTURE).getValue(BuiltinStructures.PILLAGER_OUTPOST);
            if (outpost == null || chunk.getReferencesForStructure(outpost).isEmpty()
                    || registries.lookupOrThrow(Registries.TEMPLATE_POOL).getValue(YARDS) == null) return List.of();
            var areas = new ArrayList<CliffArea>();
            for (long ref : chunk.getReferencesForStructure(outpost)) {
                var cp = ChunkPos.unpack(ref);
                if (region.getCenter().getChessboardDistance(cp) > step.directDependencies().getRadiusOf(ChunkStatus.STRUCTURE_STARTS))
                    continue;
                var owner = region.getChunk(cp.x(), cp.z(), ChunkStatus.STRUCTURE_STARTS, false);
                var start = owner.getStartForStructure(outpost);
                if (start == null || !start.isValid() || !(start.getPieces().getFirst() instanceof PoolElementStructurePiece main))
                    continue;
                for (var piece : start.getPieces()) {
                    if (piece instanceof Foundation && piece.isCloseToChunk(chunk.getPos(), 0))
                        areas.add(new CliffArea(piece.getBoundingBox(), main.getPosition(), main.getRotation()));
                }
            }
            return areas;
        }
    }

    public static CarvingMask guardFootings(CarvingMask original, StructureManager structures, ChunkAccess chunk) {
        if (chunk.getAllReferences().isEmpty()) return original;
        var registries = structures.registryAccess();
        var outpost = registries.lookupOrThrow(Registries.STRUCTURE).getValue(BuiltinStructures.PILLAGER_OUTPOST);
        if (outpost == null || chunk.getReferencesForStructure(outpost).isEmpty()
                || registries.lookupOrThrow(Registries.TEMPLATE_POOL).getValue(YARDS) == null) return original;
        var section = SectionPos.of(chunk.getPos(), chunk.getMinSectionY());
        FootingMask mask = null;
        for (var start : structures.startsForStructure(section, outpost)) {
            for (var piece : start.getPieces()) {
                if (!(piece instanceof Foundation foundation) || !foundation.isCloseToChunk(chunk.getPos(), 0)) continue;
                if (mask == null) mask = new FootingMask(original, chunk);
                if (start.getPieces().getFirst() instanceof PoolElementStructurePiece main)
                    foundation.protect(chunk, mask, new CliffArea(foundation.getBoundingBox(), main.getPosition(), main.getRotation()));
            }
        }
        return mask == null ? original : mask;
    }

    // Only the carver sees the extra exclusions. Blender and saved carving history stay on the original mask.
    static final class FootingMask extends CarvingMask {
        private final CarvingMask original;

        FootingMask(CarvingMask original, ChunkAccess chunk) {
            super(chunk.getHeight(), chunk.getMinY());
            this.original = original;
        }

        void protect(BlockPos pos) {
            super.set(pos.getX() & 15, pos.getY(), pos.getZ() & 15);
        }

        @Override public boolean get(int x, int y, int z) {
            return original.get(x, y, z) || super.get(x, y, z);
        }

        @Override public void set(int x, int y, int z) {
            original.set(x, y, z);
        }

        @Override public long[] toArray() { return original.toArray(); }
        @Override public Stream<BlockPos> stream(ChunkPos chunk) { return original.stream(chunk); }
    }

    private static final class Foundation extends StructurePiece {
        private final byte[] depths;
        private final BlockPos surveyCenter;

        Foundation(BoundingBox bounds, BlockPos surveyCenter) {
            super(FOUNDATION, 0, bounds);
            this.surveyCenter = surveyCenter;
            depths = new byte[bounds.getXSpan() * bounds.getZSpan()];
        }

        Foundation(CompoundTag tag) {
            super(FOUNDATION, tag);
            surveyCenter = BlockPos.of(tag.getLong("SurveyCenter").orElseThrow());
            depths = tag.getByteArray("Depths").orElseThrow();
        }

        @Override
        protected void addAdditionalSaveData(StructurePieceSerializationContext context, CompoundTag tag) {
            tag.putLong("SurveyCenter", surveyCenter.asLong());
            tag.putByteArray("Depths", depths);
        }

        private int index(int x, int z) {
            return (z - boundingBox.minZ()) * boundingBox.getXSpan() + x - boundingBox.minX();
        }

        private boolean graded() {
            return Math.max(boundingBox.getXSpan(), boundingBox.getZSpan()) == 96 + 2 * CliffTerrain.STRIP;
        }

        @Override
        public boolean isCloseToChunk(ChunkPos chunk, int radius) {
            // Only the main piece may raise terrain. A second rigid beard across the
            // extended bounds builds a wall immediately beyond each descending ramp.
            if (graded() && radius == net.minecraft.world.level.levelgen.Beardifier.BEARD_KERNEL_RADIUS) return false;
            return super.isCloseToChunk(chunk, radius);
        }

        private void protect(ChunkAccess chunk, FootingMask mask, CliffArea area) {
            var cp = chunk.getPos();
            for (int z = Math.max(cp.getMinBlockZ(), boundingBox.minZ()); z <= Math.min(cp.getMaxBlockZ(), boundingBox.maxZ()); z++) {
                for (int x = Math.max(cp.getMinBlockX(), boundingBox.minX()); x <= Math.min(cp.getMaxBlockX(), boundingBox.maxX()); x++) {
                    int code = depths[index(x, z)];
                    if (code < 0) continue;
                    var deck = new BlockPos(x, boundingBox.minY() + offset(code), z);
                    if (code == CLEAR) continue;
                    if (graded() && code < CLEAR) {
                        var local = area.local(deck);
                        int roof = CliffTerrain.roof(local.getX(), local.getZ());
                        if (roof > 0) {
                            for (int i = 1; i <= 3; i++) mask.protect(deck.above(roof + i));
                        }
                    }
                    int depth = supportDepth(i -> chunk.getBlockState(deck.below(i)));
                    if (depth < 0) continue;
                    for (int i = 1; i <= OutpostTerrain.MAX_FILL + 1; i++) {
                        var pos = deck.below(depth + i);
                        if (pos.getY() < chunk.getMinY()) break;
                        var state = chunk.getBlockState(pos);
                        if (!state.isSolid() || !state.getFluidState().isEmpty()) break;
                        mask.protect(pos);
                    }
                }
            }
        }

        // Keep v2 bearings (-1, 0..6), runway (8) and signed ramp grades (20..44).
        // Bit 6 marks a grass transition on new gates only.
        private static final int CLEAR = 8;
        private static final int GRADE = 32;
        private static final int TURF = 64;

        private static int offset(int code) {
            if (code <= CLEAR) return 0;
            return (code & ~TURF) - GRADE;
        }

        private boolean approaches(GenerationContext context, CliffTerrain.Columns columns, BlockPos origin, Rotation r) {
            int y = origin.getY();
            for (int gate : new int[]{12, 44, 76}) {
                // Keep the full gate lip supported, then taper to the nearest walkable contour.
                int length = 1;
                int rise = 0;
                for (; length <= CliffTerrain.THRESHOLD; length++) {
                    var end = CliffTerrain.at(origin, r, gate + 3, 72 + length);
                    int target = context.chunkGenerator().getBaseHeight(end.getX(), end.getZ(),
                            Heightmap.Types.WORLD_SURFACE_WG, context.heightAccessor(), context.randomState()) - 1;
                    if (Math.abs(target - y) > length || target < context.chunkGenerator().getSeaLevel()) continue;
                    var landing = columns.get(end).getBlock(target);
                    if (!landing.isSolid() || !landing.getFluidState().isEmpty()) continue;
                    rise = target - y - Integer.signum(target - y);
                    break;
                }
                if (length > CliffTerrain.THRESHOLD) return false;
                for (int step = 0; step < length; step++) {
                    int inset = step == 0 ? 0 : 3;
                    int grade = step == 0 ? GRADE : TURF | (GRADE + Math.clamp(rise, -step, step));
                    for (int x = gate + inset; x < gate + 8 - inset; x++) {
                        var p = CliffTerrain.at(origin, r, x, 72 + step);
                        if (!approach(context, columns, p, grade)) return false;
                    }
                }
            }
            for (int i = 0; i < CliffTerrain.STRIP; i++) {
                for (int z = 50; z <= 62; z++) {
                    if (!approach(context, columns, CliffTerrain.at(origin, r, -1 - i, z), CLEAR)
                            || !approach(context, columns, CliffTerrain.at(origin, r, 96 + i, z), CLEAR)) return false;
                }
            }
            return true;
        }

        private boolean approach(GenerationContext context, CliffTerrain.Columns columns, BlockPos p, int code) {
            var column = columns.get(p);
            int y = p.getY() + offset(code);
            for (int k = context.heightAccessor().getMaxY(); k >= y; k--) {
                var block = column.getBlock(k);
                if (!block.getFluidState().isEmpty() || k > y + CliffTerrain.MAX_CUT && !block.isAir()) return false;
            }
            if (code != CLEAR && supportDepth(i -> column.getBlock(y - i)) < 0) return false;
            depths[index(p.getX(), p.getZ())] = (byte) code;
            return true;
        }

        static Foundation plan(GenerationContext context, PoolElementStructurePiece main, BlockPos center, boolean graded) {
            var box = main.getBoundingBox();
            int y = box.minY();
            var heights = context.heightAccessor();
            if (y - OutpostTerrain.MAX_FILL - 1 < heights.getMinY() || box.maxY() > heights.getMaxY()) return null;
            // Terrain adaptation uses minY as ground level. A buried piece would carve away its own bearing.
            var bounds = new BoundingBox(box.minX(), y, box.minZ(), box.maxX(), y, box.maxZ());
            if (graded) {
                bounds = BoundingBox.fromCorners(
                        CliffTerrain.at(main.getPosition(), main.getRotation(), -CliffTerrain.STRIP, 0),
                        CliffTerrain.at(main.getPosition(), main.getRotation(), 95 + CliffTerrain.STRIP, 71 + CliffTerrain.RAMP));
            }
            var base = new Foundation(bounds, center);
            java.util.Arrays.fill(base.depths, (byte) -1);
            var columns = new CliffTerrain.Columns(context, y);
            if (graded && !base.approaches(context, columns, main.getPosition(), main.getRotation())) return null;
            for (int z = 3; z < 72; z++) {
                for (int x = 0; x < 96; x++) {
                    if (!bearing(x, z)) continue;
                    var p = main.getPosition().offset(new BlockPos(x, 0, z).rotate(main.getRotation()));
                    var column = columns.get(p);
                    int rock = graded ? CliffTerrain.rock(x, z) : 0;
                    int limit = graded ? y + CliffTerrain.ceiling(x, z) : box.maxY();
                    int roof = graded ? CliffTerrain.roof(x, z) : 0;
                    for (int h = heights.getMaxY(); h >= y; h--) {
                        var state = column.getBlock(h);
                        if (h > limit && !state.isAir() || !state.getFluidState().isEmpty()) return null;
                        if (roof > 0 && h > y + roof && h <= y + roof + 3 && !state.isSolid()) return null;
                        if (h > y && rock > 0 && state.isSolid()) rock--;
                    }
                    if (rock > 0) return null;
                    int depth = supportDepth(i -> column.getBlock(y - i));
                    if (depth < 0) return null;
                    base.depths[base.index(p.getX(), p.getZ())] = (byte) depth;
                }
            }
            return base;
        }

        @Override
        public void postProcess(WorldGenLevel level, StructureManager structures, ChunkGenerator generator,
                                RandomSource random, BoundingBox clip, ChunkPos chunk, BlockPos pivot) {
            int invalid = 0;
            BlockPos first = null;
            for (int z = Math.max(clip.minZ(), boundingBox.minZ()); z <= Math.min(clip.maxZ(), boundingBox.maxZ()); z++) {
                for (int x = Math.max(clip.minX(), boundingBox.minX()); x <= Math.min(clip.maxX(), boundingBox.maxX()); x++) {
                    int code = depths[index(x, z)];
                    if (code < 0) continue;
                    var deck = new BlockPos(x, boundingBox.minY() + offset(code), z);
                    int depth = code == CLEAR ? 0 : supportDepth(i -> level.getBlockState(deck.below(i)));
                    if (depth < 0) {
                        if (invalid++ == 0) first = deck;
                        continue;
                    }
                    boolean turf = (code & TURF) != 0;
                    if (code >= CLEAR) {
                        for (int i = 1; i <= CliffTerrain.MAX_CUT; i++) {
                            var pos = deck.above(i);
                            if (clip.isInside(pos) && !level.isEmptyBlock(pos)) level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                        }
                        if (code != CLEAR && clip.isInside(deck)) level.setBlock(deck, (turf ? Blocks.GRASS_BLOCK : Blocks.ANDESITE).defaultBlockState(), 2);
                    }
                    for (int i = depth; i > 0; i--) {
                        var pos = deck.below(i);
                        if (clip.isInside(pos)) level.setBlock(pos, (turf ? Blocks.DIRT : Blocks.POLISHED_ANDESITE).defaultBlockState(), 2);
                    }
                }
            }
            if (invalid > 0) org.slf4j.LoggerFactory.getLogger(OutpostGeneration.class).warn(
                    "Cliff {} has {} invalid late contacts, first at {}", chunk, invalid, first);
        }
    }

    public static boolean isIntentionalVanilla(StructureStart start) {
        return start != null && ((Marker)(Object) start).jeg$isIntentionalVanilla();
    }

    public static boolean enabled(ServerLevel level) {
        return Outposts.enabled(level);
    }

    public static StructureTemplatePool pool(GenerationContext context) {
        return context.registryAccess().lookupOrThrow(Registries.TEMPLATE_POOL)
                .getValue(YARDS);
    }

    static long mix(long value) {
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27)) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }

    static long site(long seed, int x, int z) {
        return mix(mix(seed ^ 0x4a45475f59415244L) ^ ((long)x << 32 | (z & 0xffffffffL)));
    }

    public static boolean vanilla(long seed, int chunkX, int chunkZ) {
        return Math.floorMod(site(seed, chunkX, chunkZ), 10) == 9;
    }

    static int choose(long hash, OutpostRegion region, int elevation, int relief, boolean dry) {
        int roll = Math.floorMod(hash, 100);
        if (dry && relief <= 5 && roll < 30) return 4;
        boolean rugged = elevation >= 32 || relief >= 14 || region == OutpostRegion.MOUNTAIN;
        if (roll >= (rugged ? 25 : 90)) return 3;
        int depot = switch (region) {
            case DESERT, BADLANDS, SAVANNA -> 75;
            case TAIGA, SNOW, MEADOW -> 25;
            default -> 50;
        };
        return Math.floorMod(mix(hash), 100) < depot ? 2 : 1;
    }

    public static int variant(ServerLevel level, BlockPos center) {
        var source = level.getChunkSource();
        return variant(level.getSeed(), center, source.getGenerator(), level, source.randomState());
    }

    private static int variant(long seed, BlockPos center, ChunkGenerator generator, LevelHeightAccessor heights, RandomState state) {
        int x = center.getX(), z = center.getZ(), y = center.getY();
        var biome = generator.getBiomeSource().getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(y),
                QuartPos.fromBlock(z), state.sampler());
        int min = y, max = y;
        boolean dry = true;
        for (int dx = -40; dx <= 40; dx += 20) {
            for (int dz = -40; dz <= 40; dz += 20) {
                int surface = generator.getBaseHeight(x + dx, z + dz, Heightmap.Types.WORLD_SURFACE_WG, heights, state);
                min = Math.min(min, surface);
                max = Math.max(max, surface);
                if (dry && max - min <= 5)
                    dry = surface == generator.getBaseHeight(x + dx, z + dz, Heightmap.Types.OCEAN_FLOOR_WG, heights, state);
            }
        }
        return choose(site(seed, x, z), OutpostRegion.of(biome), y - generator.getSeaLevel(), max - min, dry);
    }

    /**
     * Solid fills the shore fit asked for under the coastal battery: seawall columns under the gun rows, footing
     * columns over dips, and the steps out of each rear door. Columns are x, z, bottom, top (inclusive).
     */
    private static final class Seawall extends StructurePiece {
        private final int[] columns;
        private final boolean fillOnly;

        Seawall(List<CoastalTerrain.Support> support) {
            super(SEAWALL, 0, span(support));
            fillOnly = true;
            columns = new int[support.size() * 4];
            for (int i = 0; i < support.size(); i++) {
                var s = support.get(i);
                columns[4 * i] = s.x();
                columns[4 * i + 1] = s.z();
                columns[4 * i + 2] = s.bottom();
                columns[4 * i + 3] = s.top();
            }
        }

        Seawall(CompoundTag tag) {
            super(SEAWALL, tag);
            columns = tag.getIntArray("Columns").orElseThrow();
            fillOnly = tag.getBooleanOr("FillOnly", false);
            if (columns.length % 4 != 0) throw new IllegalArgumentException("Incomplete seawall column");
        }

        @Override
        public boolean isCloseToChunk(ChunkPos chunk, int radius) {
            // The lowest footing is below sea level. A rigid beard would cut a trench around the landings.
            if (fillOnly && radius == net.minecraft.world.level.levelgen.Beardifier.BEARD_KERNEL_RADIUS) return false;
            return super.isCloseToChunk(chunk, radius);
        }

        private static BoundingBox span(List<CoastalTerrain.Support> support) {
            int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE;
            int x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
            for (var s : support) {
                x0 = Math.min(x0, s.x()); x1 = Math.max(x1, s.x());
                z0 = Math.min(z0, s.z()); z1 = Math.max(z1, s.z());
                y0 = Math.min(y0, s.bottom()); y1 = Math.max(y1, s.top());
            }
            return new BoundingBox(x0, y0, z0, x1, y1, z1);
        }

        @Override
        protected void addAdditionalSaveData(StructurePieceSerializationContext context, CompoundTag tag) {
            tag.putIntArray("Columns", columns);
            if (fillOnly) tag.putBoolean("FillOnly", true);
        }

        @Override
        public void postProcess(WorldGenLevel level, StructureManager structures, ChunkGenerator generator,
                                RandomSource random, BoundingBox clip, ChunkPos chunk, BlockPos pivot) {
            var pos = new BlockPos.MutableBlockPos();
            for (int i = 0; i < columns.length; i += 4) {
                int x = columns[i], z = columns[i + 1];
                if (!clip.isInside(x, clip.minY(), z)) continue;
                int weather = Math.floorMod(x * 31 + z * 17, 7);
                var block = weather == 0 ? Blocks.MOSSY_STONE_BRICKS : weather == 1 ? Blocks.CRACKED_STONE_BRICKS : Blocks.STONE_BRICKS;
                for (int y = columns[i + 2]; y <= columns[i + 3]; y++) {
                    pos.set(x, y, z);
                    if (!clip.isInside(pos)) continue;
                    var current = level.getBlockState(pos);
                    if (!current.hasBlockEntity() && (current.canBeReplaced() || fillOnly && (current.is(Blocks.SEAGRASS)
                            || current.is(Blocks.TALL_SEAGRASS) || current.is(Blocks.KELP) || current.is(Blocks.KELP_PLANT))))
                        level.setBlock(pos, block.defaultBlockState(), 2);
                }
            }
        }
    }

    private record Shore(PoolElementStructurePiece piece, List<CoastalTerrain.Support> support) {}

    static OutpostProfile profile(ServerLevel level, StructureStart start, PoolElementStructurePiece main, int version) {
        var source = level.getChunkSource();
        var terrain = new OutpostTerrain(source.getGenerator(), level, source.randomState());
        var chunk = start.getChunkPos();
        var battery = start.getPieces().stream().filter(PoolElementStructurePiece.class::isInstance)
                .map(PoolElementStructurePiece.class::cast)
                .filter(p -> p != main && p.getElement() instanceof SinglePoolElement e
                        && CoastalBatteryLayout.find(e.getTemplateLocation()).isPresent())
                .map(p -> new OutpostProfile.Battery(p.getPosition(), p.getRotation(),
                        ((SinglePoolElement) p.getElement()).getTemplateLocation()))
                .findFirst();
        var center = start.getPieces().stream().filter(Foundation.class::isInstance)
                .map(p -> ((Foundation) p).surveyCenter).findFirst().orElse(main.getBoundingBox().getCenter());
        var survey = terrain.survey(center, site(level.getSeed(), chunk.x(), chunk.z()), battery);
        return new OutpostProfile(version, survey.seed(), survey.region(), survey.relief(), survey.dry(), battery);
    }

    private static Optional<SinglePoolElement> element(GenerationContext context, StructureTemplatePool pool,
                                                        Identifier id, int width, int height, int depth) {
        return pool.getTemplates().stream().map(pair -> pair.getFirst())
                .filter(SinglePoolElement.class::isInstance).map(SinglePoolElement.class::cast)
                .filter(single -> id.equals(single.getTemplateLocation())).findFirst()
                .filter(single -> context.structureTemplateManager().get(id).map(template -> {
                    var size = template.getSize();
                    return size.getX() == width && size.getY() == height && size.getZ() == depth;
                }).orElse(false));
    }

    private static PoolElementStructurePiece piece(GenerationContext context, SinglePoolElement element,
                                                    BlockPos origin, Rotation rotation) {
        var manager = context.structureTemplateManager();
        return new PoolElementStructurePiece(manager, element, origin, element.getGroundLevelDelta(), rotation,
                element.getBoundingBox(manager, origin, rotation), JigsawStructure.DEFAULT_LIQUID_SETTINGS);
    }

    public static GenerationStub yard(GenerationContext context, BlockPos center, StructureTemplatePool pool) {
        var terrain = new OutpostTerrain(context.chunkGenerator(), context.heightAccessor(), context.randomState());
        var chunk = context.chunkPos();
        var profile = terrain.survey(center, site(context.seed(), chunk.x(), chunk.z()), Optional.empty());
        if (profile.relief() >= 30) {
            var cliff = element(context, pool, Outposts.regional(Outposts.CLIFF), 96, 56, 72);
            if (cliff.isPresent()) {
                long begin = System.nanoTime();
                var face = terrain.cliff(center, profile.relief());
                if (face.isPresent()) {
                    var f = face.get();
                    var main = piece(context, cliff.get(), f.origin(), f.rotation());
                    long selectedAt = System.nanoTime();
                    var base = Foundation.plan(context, main, center, f.graded());
                    org.slf4j.LoggerFactory.getLogger(OutpostGeneration.class).debug(
                            "Cliff {} selection={} ms foundation={} ms supported={}", chunk,
                            (selectedAt - begin) / 1_000_000, (System.nanoTime() - selectedAt) / 1_000_000, base != null);
                    if (base != null) return new GenerationStub(center, builder -> {
                        builder.addPiece(main);
                        builder.addPiece(base);
                        if (f.graded()) builder.addPiece(CliffBlend.plan(context, f.origin(), f.rotation()));
                    });
                }
            }
        }
        int family = profile.family();
        var id = Outposts.regional(family);
        int size = family == Outposts.AIRFIELD ? 80 : 48;
        var selected = element(context, pool, id, size, 25, size);
        if (selected.isEmpty()) {
            int fallback = variant(context.seed(), center, context.chunkGenerator(), context.heightAccessor(), context.randomState());
            var fallbackId = Reference.id("outpost/yard_" + Outposts.variantName(fallback));
            int span = fallback == Outposts.AIRFIELD ? 80 : 48;
            selected = element(context, pool, fallbackId, span, 25, span);
        }
        var element = selected.orElseThrow(() -> new IllegalStateException("Missing base yard for " + id));
        var rotation = Rotation.getRandom(context.random());
        var bounds = element.getBoundingBox(context.structureTemplateManager(), BlockPos.ZERO, rotation);
        var origin = center.offset(-bounds.getCenter().getX(), -element.getGroundLevelDelta(), -bounds.getCenter().getZ());
        var main = piece(context, element, origin, rotation);
        var layout = CoastalBatteryLayout.CASEMATES;
        var sizeCoast = layout.size();
        var shore = element(context, pool, layout.template(), sizeCoast.getX(), sizeCoast.getY(), sizeCoast.getZ())
                .filter(e -> id.equals(element.getTemplateLocation()))
                .flatMap(e -> terrain.battery(center, main.getBoundingBox(), origin, rotation, family == Outposts.AIRFIELD)
                        .map(fit -> new Shore(piece(context, e, fit.origin(), fit.rotation()), fit.support())))
                .filter(s -> !s.piece().getBoundingBox().intersects(main.getBoundingBox()));
        return new GenerationStub(center, builder -> {
            builder.addPiece(main);
            shore.ifPresent(s -> {
                builder.addPiece(s.piece());
                if (!s.support().isEmpty()) builder.addPiece(new Seawall(s.support()));
            });
        });
    }
}
