package ttv.migami.jeg.outpost;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.function.LongPredicate;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.levelgen.structure.*;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.phys.AABB;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.mixin.OutpostRepairTemplateAccessor;
import ttv.migami.jeg.outpost.OutpostSites.Site;

final class OutpostUpgradePlan {
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final List<Property<?>> FIXED_PROPERTIES = List.of(BlockStateProperties.AXIS,
            BlockStateProperties.HORIZONTAL_FACING, BlockStateProperties.HALF, BlockStateProperties.SLAB_TYPE,
            BlockStateProperties.WATERLOGGED);
    private static final int ORIGINAL_DEPTH = 6;
    private static final int MAX_DEPTH = 16;
    private static final Identifier ASURINE = Identifier.fromNamespaceAndPath("create", "asurine");
    private static final Set<Block> ROCK = Set.of(Blocks.STONE, Blocks.ANDESITE, Blocks.DIORITE,
            Blocks.GRANITE, Blocks.GRAVEL, Blocks.DEEPSLATE, Blocks.TUFF);
    private static final Set<Block> SURFACE = Set.of(Blocks.GRASS_BLOCK, Blocks.PODZOL, Blocks.MOSS_BLOCK,
            Blocks.COARSE_DIRT, Blocks.ROOTED_DIRT, Blocks.PACKED_MUD);
    private static final Set<Block> SOIL = Set.of(Blocks.DIRT, Blocks.SAND, Blocks.SANDSTONE, Blocks.RED_SAND, Blocks.SNOW_BLOCK);
    private static final Set<Block> PLANTS = Set.of(Blocks.BUSH, Blocks.SHORT_GRASS, Blocks.TALL_GRASS, Blocks.FERN,
            Blocks.LARGE_FERN, Blocks.SNOW, Blocks.SHORT_DRY_GRASS, Blocks.TALL_DRY_GRASS, Blocks.DEAD_BUSH);
    private final ServerLevel level;
    private final OutpostUpgrade.Candidate candidate;
    private final Site site;
    private final int variant;
    private final Map<BlockPos, BlockState> old = new HashMap<>();
    private final Map<BlockPos, BlockState> target = new LinkedHashMap<>();
    private final Map<BlockPos, CompoundTag> originalTags = new HashMap<>();
    private final Map<BlockPos, CompoundTag> tags = new HashMap<>();
    private final Set<BlockPos> towerCannons = new HashSet<>();
    private final LinkedHashMap<BlockPos, BlockState> edits = new LinkedHashMap<>();
    private final boolean vanilla;
    private final boolean force;
    private int forcedSoil;
    private BlockPos lootSource;
    private final Map<BlockPos, BlockEntity> entities = new HashMap<>();
    final Path backup;
    private AABB area;
    private OutpostVegetation vegetation;

    OutpostUpgradePlan(ServerLevel level, OutpostUpgrade.Candidate candidate) {
        this(level, candidate, false);
    }

    OutpostUpgradePlan(ServerLevel level, OutpostUpgrade.Candidate candidate, boolean force) {
        this.level = level;
        this.candidate = candidate;
        site = candidate.site();
        vanilla = candidate.start() != null;
        this.force = force && vanilla;
        variant = Math.max(1, site.variant);
        area = bounds(MAX_DEPTH);
        backup = path(level, site);
    }

    private AABB bounds(int depth) {
        return vanilla ? site.bounds().expandTowards(0, -Math.clamp(site.origin.getY() - level.getMinY(), 0, depth), 0)
                .expandTowards(0, 1, 0) : site.bounds();
    }

    static Path path(ServerLevel level, Site site) {
        return level.getServer().getWorldPath(LevelResource.ROOT).resolve("jeg-outpost-upgrades")
                .resolve("v" + OutpostUpgrade.VERSION + "-" + site.origin.asLong() + ".nbt");
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalArgumentException(reason);
    }

    String run(boolean apply) throws IOException {
        return run(apply, level::areEntitiesLoaded);
    }

    String run(boolean apply, LongPredicate loaded) throws IOException {
        require(OutpostUpgrade.SERIALIZER_ERROR == null, OutpostUpgrade.SERIALIZER_ERROR);
        var sites = OutpostSites.get(level);
        require(!level.getDataStorage().computeIfAbsent(OutpostRepairData.TYPE).jobs.containsKey(site.origin),
                "repair or defeat record");
        require(site.alertUntil <= level.getGameTime() && site.attackedUntil <= level.getGameTime(), "under attack");
        if (vanilla) {
            var start = candidate.start();
            var cp = start.getChunkPos();
            var chunk = level.getChunkSource().getChunkNow(cp.x(), cp.z());
            require(chunk != null, "unloaded start chunk");
            require(chunk.getStartForStructure(start.getStructure()) == start && start.isValid()
                    && !OutpostGeneration.isIntentionalVanilla(start) && start.getPieces().contains(candidate.tower())
                    && level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getResourceKey(start.getStructure())
                    .filter(BuiltinStructures.PILLAGER_OUTPOST::equals).isPresent(), "no eligible vanilla start");
        }
        var previous = Files.exists(backup) ? readBackup() : null;
        // Original v1 fingerprints cover six blocks below the yard.
        if (vanilla && previous != null) {
            int depth = previous.getIntOr("depth", ORIGINAL_DEPTH);
            require(depth == ORIGINAL_DEPTH || depth == MAX_DEPTH, "backup conflict: invalid depth");
            area = bounds(depth);
        }
        checkArea(loaded);
        if (previous != null) {
            var current = fingerprint(false);
            if (current.equals(previous.getStringOr("afterHash", ""))) {
                // This detects orphaned conversion assets during registration recovery, independent of occupancy.
                require(!vanilla || level.getEntities((Entity) null, area.inflate(2),
                        e -> e instanceof VehicleEntity || e instanceof Pillager && e.entityTags().contains(OutpostGuards.MARK)
                                && !sites.guards.containsKey(e.getUUID())).isEmpty(),
                        "backup conflict: check orphaned assets before registration " + backup);
                if (apply) register(previous);
                return (apply ? "Upgraded" : "Ready") + ": recover registration only " + backup;
            }
            require(current.equals(previous.getStringOr("beforeHash", "")),
                    "backup conflict: mixed or modified yard, compare against changes offline " + backup);
        }
        if (!vanilla && site.variant > 0 && level.getBlockState(site.at(17, 1, 47)).is(Blocks.BELL)
                && !level.getBlockState(site.at(20, 1, 47)).is(Blocks.BELL)) {
            if (apply) {
                site.layoutVersion = OutpostUpgrade.VERSION;
                sites.setDirty();
            }
            return "Already current";
        }
        yard(false);
        require(target.getOrDefault(site.at(17, 1, 47), AIR).is(Blocks.BELL), "missing widened layout");
        if (vanilla) tower();
        else yard(true);
        for (var it = old.entrySet().iterator(); it.hasNext();) {
            var e = it.next();
            var pos = e.getKey();
            var actual = level.getBlockState(pos);
            var expected = e.getValue();
            if (vanilla && (actual.isAir() || canForceSoil(pos, actual)
                    || pos.getY() == site.origin.getY() && actual.is(Blocks.GRASS_BLOCK))) {
                // A missing block must not exempt a neighbouring terrace from the ground checks.
                it.remove();
                continue;
            }
            if (!actual.is(expected.getBlock())) {
                if (!vanilla && expected.is(Blocks.GRASS_BLOCK) && actual.is(Blocks.DIRT)
                        && target.getOrDefault(pos, AIR).is(Blocks.GRASS_BLOCK)) continue;
                throw new IllegalArgumentException("modified " + pos.toShortString() + " expected " + expected + " found " + actual);
            }
            if (vanilla) {
                for (var property : FIXED_PROPERTIES) {
                    require(!expected.hasProperty(property) || actual.getValue(property).equals(expected.getValue(property)),
                            "modified block at " + pos.toShortString());
                }
            }
            if (!target.containsKey(pos)) target.put(pos, AIR);
        }
        if (vanilla) {
            vegetation = new OutpostVegetation(level, area, old.keySet());
            terrain();
        }
        for (var e : target.entrySet()) {
            var pos = e.getKey();
            var actual = level.getBlockState(pos);
            var next = e.getValue();
            require(area.contains(pos.getCenter()), "edit out of bounds");
            if (actual == next || actual.isAir() && next.isAir()) continue;
            if (!vanilla && old.containsKey(pos) && old.get(pos) == next) continue;
            boolean override = canForceSoil(pos, actual);
            if (!override && !old.containsKey(pos) && !actual.isAir() && !(vanilla ? vegetation.canClear(pos, actual) : plant(actual))
                    && !(vanilla && soil(actual) && pos.getY() <= site.origin.getY() + 5)) {
                if (!vanilla && next.isAir()) continue;
                throw new IllegalArgumentException("obstruction " + actual + " at " + pos.toShortString());
            }
            if (override) forcedSoil++;
            else if (vanilla && !old.containsKey(pos) && soil(actual)) checkGround(pos);
            if (actual.hasBlockEntity()) protect(pos, actual);
            edits.put(pos, next);
        }
        require(!edits.isEmpty() && edits.size() <= 48000, "unexpected edit count");
        if (vanilla) {
            var destination = site.at(25, 16, 6);
            require(lootSource != null && !target.getOrDefault(lootSource, AIR).is(Blocks.CHEST)
                    && (level.getBlockState(lootSource).isAir() || edits.containsKey(lootSource))
                    && edits.getOrDefault(destination, AIR).is(Blocks.CHEST)
                    && target.values().stream().filter(s -> s.is(Blocks.CHEST)).count() == 1, "unsafe loot transfer");
            // Never install a second copy of the loot table while the original still exists.
            if (tags.containsKey(destination)) edits.putFirst(lootSource, edits.get(lootSource));
        }
        var moves = force ? new OutpostRelocation(level, area) : null;
        var occupants = level.getEntities((Entity) null, area.inflate(1), e -> !(e instanceof Mob) && !e.isSpectator());
        if (moves != null) occupants = occupants.stream().sorted(Comparator.comparing(Entity::getUUID)).toList();
        for (var entity : occupants) {
            var box = entity.getBoundingBox();
            if (entity instanceof BlockAttachedEntity) box = box.inflate(1);
            else if (!area.intersects(box)) continue;
            if (vanilla && entity instanceof net.minecraft.world.entity.player.Player)
                throw new IllegalArgumentException(force ? "player in yard at " + entity.blockPosition().toShortString()
                        : "player in yard");
            for (var p : BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY - .1, box.minZ),
                    BlockPos.containing(box.maxX, box.maxY, box.maxZ))) {
                if (!edits.containsKey(p)) continue;
                if (moves == null) throw new IllegalArgumentException("occupied at " + p.toShortString());
                require(moves.plan(entity, p.immutable()), "occupied at " + p.toShortString()
                        + " by " + BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()));
                break;
            }
        }
        for (var e : tags.entrySet()) {
            var p = e.getKey();
            if (!edits.containsKey(p)) continue;
            var be = BlockEntity.loadStatic(p, edits.get(p), e.getValue(), level.registryAccess());
            require(be != null, "invalid block entity at " + p.toShortString());
            entities.put(p, be);
        }
        String detail = Outposts.variantName(variant) + ", " + edits.size() + " changes";
        if (moves != null) detail += ", force soil edits=" + forcedSoil + ", " + moves.summary();
        if (previous != null) {
            var pending = new CompoundTag();
            if (moves != null) moves.writeJournal(pending);
            require(Objects.equals(previous.get("forceMoves"), pending.get("forceMoves")),
                    "backup conflict: relocation plan changed, compare offline " + backup);
            var blocks = previous;
            if (previous.contains("forceMoves")) {
                blocks = previous.copy();
                blocks.remove("forceMoves");
            }
            require(blocks.equals(journal()), "backup conflict: plan changed, compare offline " + backup);
            detail += ", resume from intact original";
        }
        if (!apply) return "Ready: " + detail;
        if (previous == null) previous = save(moves);
        if (moves != null) moves.apply();
        OutpostRelocation.protectMobs(level, area, edits);
        writeBlocks();
        register(previous);
        return "Upgraded: " + detail;
    }

    void writeBlocks() {
        OutpostUpgrade.applying = level;
        try {
            for (var e : edits.entrySet()) {
                var p = e.getKey();
                var state = e.getValue();
                require(level.setBlock(p, state, Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS),
                        "write failed, inspect backup " + backup);
                var be = entities.get(p);
                if (be != null) {
                    level.setBlockEntity(be);
                    be.setChanged();
                }
            }
        } finally {
            OutpostUpgrade.applying = null;
        }
    }

    private void register(CompoundTag journal) {
        var sites = OutpostSites.get(level);
        var registered = vanilla ? sites.register(level, site.origin, site.rotation, variant, true) : site;
        registered.journalPresent = true;
        OutpostUpgrade.certify(level, registered, journal);
        registered.variant = variant;
        registered.layoutVersion = OutpostUpgrade.VERSION;
        sites.setDirty();
    }

    private void checkArea(LongPredicate loaded) {
        var min = BlockPos.containing(area.minX, area.minY, area.minZ);
        var max = BlockPos.containing(area.maxX - 1, area.maxY - 1, area.maxZ - 1);
        require(level.getWorldBorder().isWithinBounds(min) && level.getWorldBorder().isWithinBounds(max), "world border");
        require(level.isInWorldBounds(min) && level.isInWorldBounds(max), "build height");
        for (var other : OutpostSites.get(level).all.values())
            require(other == site || !other.bounds().intersects(area), "overlapping site");
        for (int x = (min.getX() - 1) >> 4; x <= (max.getX() + 1) >> 4; x++)
            for (int z = (min.getZ() - 1) >> 4; z <= (max.getZ() + 1) >> 4; z++)
                require(loaded.test(ChunkPos.pack(x, z)), "unloaded entities in chunk " + x + ", " + z);
        var registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        var checked = new HashSet<Map.Entry<Structure, Long>>();
        String unresolved = null;
        for (int x = min.getX() >> 4; x <= max.getX() >> 4; x++) {
            for (int z = min.getZ() >> 4; z <= max.getZ() >> 4; z++) {
                var chunk = level.getChunkSource().getChunkNow(x, z);
                require(chunk != null, "unloaded chunk " + x + ", " + z);
                for (var entry : chunk.getAllReferences().entrySet()) {
                    if (entry.getValue().isEmpty()) continue;
                    if (registry.getResourceKey(entry.getKey()).filter(BuiltinStructures.PILLAGER_OUTPOST::equals).isPresent()) {
                        require(entry.getValue().size() == 1 && (!vanilla
                                || entry.getValue().contains(candidate.start().getChunkPos().pack())), "other outpost");
                        continue;
                    }
                    for (long ref : entry.getValue()) {
                        var cp = ChunkPos.unpack(ref);
                        if (!checked.add(Map.entry(entry.getKey(), ref))) continue;
                        require(checked.size() <= 32, "too many nearby structures");
                        var start = OutpostUpgrade.referenced(level, cp, entry.getKey());
                        if (start == null || !start.isValid()) {
                            unresolved = "unresolved structure overlap " + registry.getKey(entry.getKey()) + " " + cp;
                            continue;
                        }
                        require(!AABB.of(start.getBoundingBox()).intersects(area), "structure overlap");
                    }
                }
            }
        }
        require(unresolved == null, unresolved);
        require(!level.isCloseToVillage(site.center, 4), "near village");
    }

    private List<StructureBlockInfo> blocks(Identifier id) {
        var template = level.getStructureManager().get(id).orElseThrow(() -> new IllegalArgumentException("missing " + id));
        var palettes = ((OutpostRepairTemplateAccessor) template).jeg$palettes();
        require(palettes.size() == 1 && palettes.getFirst().blocks().size() <= 160000, "unsupported template");
        return palettes.getFirst().blocks();
    }

    private void yard(boolean previous) {
        String name = previous && site.variant == 0 ? "yard_v1" :
                (previous ? "upgrade/" : "") + "yard_" + Outposts.variantName(variant);
        var base = variant == Outposts.AIRFIELD ? site.at(-16, 0, -32) : site.origin;
        for (var info : blocks(Reference.id("outpost/" + name))) {
            var p = base.offset(info.pos().rotate(site.rotation));
            require(area.contains(p.getCenter()), "template out of bounds");
            var state = info.state().rotate(site.rotation);
            if (previous) {
                if (!state.isAir()) old.put(p, state);
                if (info.nbt() != null) originalTags.put(p, info.nbt());
            } else {
                target.put(p, state);
                if (info.nbt() != null && !state.is(Blocks.CHEST) && !state.is(Blocks.BARREL)) tags.put(p, info.nbt().copy());
            }
        }
    }

    private void tower() {
        var piece = candidate.tower();
        for (var info : blocks(Identifier.withDefaultNamespace("pillager_outpost/watchtower"))) {
            var p = piece.getPosition().offset(info.pos().rotate(piece.getRotation()));
            var state = info.state().rotate(piece.getRotation());
            if (state.isAir() || state.is(Blocks.JIGSAW)) continue;
            require(area.contains(p.getCenter()), "tower out of bounds");
            if (state.is(Blocks.CHEST)) {
                require(lootSource == null && info.nbt() != null && "minecraft:chests/pillager_outpost"
                        .equals(info.nbt().getStringOr("LootTable", "")), "unknown tower loot");
                lootSource = p;
            }
            old.put(p, state);
            if (info.nbt() != null) originalTags.put(p, info.nbt());
        }
        for (var info : blocks(Identifier.withDefaultNamespace("pillager_outpost/watchtower_overgrown"))) {
            var p = piece.getPosition().offset(info.pos().rotate(piece.getRotation()));
            if (level.getBlockState(p).is(info.state().getBlock()) && !info.state().isAir()
                    && !info.state().is(Blocks.JIGSAW)) old.put(p, info.state().rotate(piece.getRotation()));
        }
        for (var part : candidate.start().getPieces()) {
            if (!(part instanceof PoolElementStructurePiece pool) || !(pool.getElement() instanceof SinglePoolElement single)) continue;
            var id = single.getTemplateLocation();
            if (id == null || !id.toString().startsWith("minecraft:pillager_outpost/feature_")
                    || id.getPath().endsWith("_plate")) continue;
            for (var info : blocks(id)) {
                if (info.state().isAir() || info.state().is(Blocks.JIGSAW)) continue;
                var p = pool.getPosition().offset(info.pos().rotate(pool.getRotation()));
                if (area.contains(p.getCenter())) old.put(p, info.state().rotate(pool.getRotation()));
            }
        }
        require(old.size() > 500 && target.getOrDefault(site.at(25, 16, 6), AIR).is(Blocks.CHEST), "unknown tower");
        var towerBox = piece.getBoundingBox();
        var operatorBox = OutpostTowerCannon.operatorBounds(candidate.start(), piece);
        // The stock watchtower has one firing gap centered on each side of its upper railing.
        var railingCenter = piece.getPosition().offset(new BlockPos(7, 14, 7).rotate(piece.getRotation()));
        for (var outward : Direction.Plane.HORIZONTAL) {
            var pos = railingCenter.relative(outward, 6);
            if (!towerBox.isInside(pos) || !area.contains(pos.getCenter()) || old.containsKey(pos)) continue;
            var actual = level.getBlockState(pos);
            if (!OutpostTowerCannon.isCannon(actual)) continue;
            require(operatorBox != null && OutpostTowerCannon.isPristine(level, pos, actual, outward, operatorBox),
                    "protected cannon at " + pos.toShortString());
            towerCannons.add(pos);
            old.put(pos, actual);
        }
    }

    private static boolean earth(BlockState state) {
        return state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.COARSE_DIRT)
                || state.is(Blocks.ROOTED_DIRT) || state.is(Blocks.PODZOL);
    }

    private boolean canForceSoil(BlockPos pos, BlockState state) {
        if (!force || !earth(state) || state.hasBlockEntity() || !state.getFluidState().isEmpty()) return false;
        int height = pos.getY() - site.origin.getY();
        if (height < 0 || height > 25) return false;
        if (height <= 5) return true;
        if (!state.is(Blocks.DIRT)) return false;
        for (var dir : net.minecraft.core.Direction.values()) {
            var side = pos.relative(dir);
            if (!level.hasChunkAt(side)) return false;
            var neighbor = level.getBlockState(side);
            if (soil(neighbor) || !neighbor.getFluidState().isEmpty() || neighbor.getBlock() instanceof FallingBlock)
                return false;
        }
        return true;
    }

    private boolean soil(BlockState s) {
        return SOIL.contains(s.getBlock()) || SURFACE.contains(s.getBlock()) || rock(s);
    }

    private boolean rock(BlockState s) {
        return ROCK.contains(s.getBlock()) || ASURINE.equals(BuiltInRegistries.BLOCK.getKey(s.getBlock()));
    }

    private boolean support(BlockPos p, BlockState state) {
        // A suspended sand or gravel stack can fall on the first neighbour update.
        // Leave a backed stack intact, but never extend the search past the journal.
        while (state.getBlock() instanceof FallingBlock && soil(state)) {
            if (p.getY() <= area.minY) return false;
            p = p.below();
            state = level.getBlockState(p);
        }
        return soil(state) || ore(state) || p.getY() == level.getMinY() && state.is(Blocks.BEDROCK);
    }

    private boolean ore(BlockState s) {
        var id = BuiltInRegistries.BLOCK.getKey(s.getBlock());
        return (id.getNamespace().equals("minecraft") || id.getNamespace().equals("create"))
                && id.getPath().endsWith("_ore") && !s.hasBlockEntity() && s.getFluidState().isEmpty()
                && s.isSolidRender();
    }

    private boolean rockLayer(BlockPos p) {
        var below = level.getBlockState(p.below());
        if (!rock(below) && !ore(below)) return false;
        int adjacent = 0;
        for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            var side = p.relative(dir);
            if (level.hasChunkAt(side) && rock(level.getBlockState(side))) adjacent++;
        }
        return adjacent >= 2;
    }

    private boolean craterRim(BlockPos top, BlockPos column) {
        if (top.getY() > column.getY() + 1
                || !(level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator)) return false;
        int gaps = 0;
        for (var p : BlockPos.betweenClosed(column.offset(-4, 0, -4), column.offset(4, 0, 4))) {
            if (area.contains(p.getCenter()) && level.getBlockState(p).isAir()
                    && level.getBlockState(p.below()).isAir() && ++gaps >= 4) return true;
        }
        return false;
    }

    private boolean plant(BlockState s) {
        return PLANTS.contains(s.getBlock()) || s.is(BlockTags.FLOWERS);
    }

    private final Map<BlockPos, BlockPos> checkedGround = new HashMap<>();

    private boolean shallowPatch(BlockPos column, BlockPos top) {
        if (top.getY() > column.getY() + 1 || top.equals(column) && !level.getBlockState(top).is(Blocks.DIRT))
            return false;
        // Bound the connected floor footprint, including mixed flush and raised cells.
        var patch = new ArrayList<BlockPos>(4);
        patch.add(column);
        for (int i = 0; i < patch.size(); i++) {
            var ground = patch.get(i);
            var base = level.getBlockState(ground);
            var cap = level.getBlockState(ground.above());
            if (!(base.is(Blocks.DIRT) || base.is(Blocks.GRASS_BLOCK))
                    || !level.getBlockState(ground.below()).is(Blocks.DIRT) || old.containsKey(ground)) return false;
            if (soil(cap) && (!(cap.is(Blocks.DIRT) || cap.is(Blocks.GRASS_BLOCK) || cap.is(Blocks.COARSE_DIRT))
                    || soil(level.getBlockState(ground.above(2))))) return false;
            for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                var side = ground.relative(dir);
                if (!level.hasChunkAt(side)) return false;
                if (patch.contains(side) || !level.getBlockState(side).is(Blocks.DIRT)
                        && !soil(level.getBlockState(side.above()))) continue;
                if (!area.contains(side.getCenter()) || patch.size() == 4) return false;
                for (var other : patch)
                    if (Math.abs(side.getX() - other.getX()) > 1 || Math.abs(side.getZ() - other.getZ()) > 1)
                        return false;
                patch.add(side);
            }
        }
        return true;
    }

    private void checkGround(BlockPos pos) {
        var column = pos.atY(site.origin.getY());
        var top = checkedGround.get(column);
        boolean checked = top != null;
        if (!checked) {
            top = column;
            while (soil(level.getBlockState(top.above())) && !old.containsKey(top.above())) top = top.above();
            // Validate the underlying non-earth cells against their own cap.
            while (force && top.getY() > column.getY() && level.getBlockState(top).is(Blocks.DIRT))
                top = top.below();
            checkedGround.put(column, top);
        }
        require(pos.getY() <= top.getY(), "disconnected terrain at " + pos.toShortString());
        if (checked || shallowPatch(column, top)) return;
        var cap = level.getBlockState(top);
        var reason = "possible construction " + cap + " at " + top.toShortString();
        boolean sand = cap.is(Blocks.SAND) || cap.is(Blocks.RED_SAND);
        var source = level.getChunkSource();
        boolean noise = source.getGenerator() instanceof NoiseBasedChunkGenerator;
        var below = level.getBlockState(top.below());
        var above = level.getBlockState(top.above());
        require(sand || SURFACE.contains(cap.getBlock())
                || cap.is(Blocks.DIRT) && (old.containsKey(top.above())
                        || above.is(BlockTags.LOGS) && vegetation.canClear(top.above(), above)
                        || top.equals(column) && (rock(below) || below.isAir()) && craterRim(top, column))
                || noise && top.equals(column) && rock(cap) && rockLayer(top), reason);
        boolean rocky = rock(cap);
        for (var p = top.below(); p.getY() >= column.getY() - 1; p = p.below()) {
            var layer = level.getBlockState(p);
            if (sand) {
                require(layer.is(cap.getBlock()) || layer.is(Blocks.SANDSTONE), reason);
            } else if (p.getY() < column.getY()) {
                require(rocky ? rock(layer) || ore(layer) : layer.is(Blocks.DIRT)
                        || top.getY() - p.getY() >= 4 && layer.is(Blocks.STONE)
                        || noise && (ore(layer) || rock(layer) && rockLayer(p)
                                || (rock(layer) || layer.isAir()) && craterRim(top, column)), reason);
            } else if (rock(layer)) {
                require(noise && rockLayer(p), reason);
                rocky = true;
            } else {
                require(!rocky && (layer.is(Blocks.DIRT) || layer.isAir() && craterRim(top, column)), reason);
            }
        }
        int sides = 0;
        for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            var side = top.relative(dir);
            if (!level.hasChunkAt(side) || soil(level.getBlockState(side)) || old.containsKey(side)) continue;
            sides++;
            if (top.getY() > column.getY() && straightEdge(top, dir)) {
                int lowerBase = source.getGenerator().getBaseHeight(side.getX(), side.getZ(),
                        Heightmap.Types.OCEAN_FLOOR_WG, level, source.randomState());
                require(lowerBase <= top.getY() || SURFACE.contains(level.getBlockState(side.below()).getBlock())
                        && adaptedSurface(side.below()) && adaptedSurface(top), reason + ", straight terrace above cut ground");
            }
        }
        if (sides >= 2) {
            for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                var side = top.relative(dir).below();
                require(!level.hasChunkAt(side) || soil(level.getBlockState(side)) || old.containsKey(side)
                        || (level.getBlockState(side).isAir() || vegetation.canClear(side, level.getBlockState(side)))
                        && craterRim(top, column), reason);
            }
        }
        // Sample ordinary continuous turf sparsely. Check raised edges against untouched generator noise.
        if (sides > 0 || (top.getX() & 7) == 0 && (top.getZ() & 7) == 0) {
            int base = source.getGenerator().getBaseHeight(top.getX(), top.getZ(),
                    Heightmap.Types.OCEAN_FLOOR_WG, level, source.randomState());
            require(top.getY() < base || top.getY() == base && SURFACE.contains(cap.getBlock()) && adaptedSurface(top),
                    reason + ", generator surface " + base);
        }
    }

    private final Map<ChunkPos, Beardifier> adjustments = new HashMap<>();

    private boolean adaptedSurface(BlockPos top) {
        var source = level.getChunkSource();
        if (!(source.getGenerator() instanceof NoiseBasedChunkGenerator generator)) return false;
        var cp = ChunkPos.containing(top);
        var adjustment = adjustments.computeIfAbsent(cp, chunk -> {
            // Reproduce the generator's full terrain adjustment, including non-overlapping
            // underground structures. Beardifier follows references synchronously, so every
            // contributing start must be present already. checkArea ruled out overlaps.
            var loaded = source.getChunkNow(chunk.x(), chunk.z());
            if (loaded == null) return Beardifier.EMPTY;
            for (var entry : loaded.getAllReferences().entrySet()) {
                if (entry.getValue().isEmpty() || entry.getKey().terrainAdaptation() == TerrainAdjustment.NONE) continue;
                for (long ref : entry.getValue()) {
                    var pos = ChunkPos.unpack(ref);
                    var origin = source.getChunkNow(pos.x(), pos.z());
                    if (origin == null) return Beardifier.EMPTY;
                    var start = origin.getStartForStructure(entry.getKey());
                    if (start == null || !start.isValid() || !start.getChunkPos().equals(pos)
                            || start.getStructure() != entry.getKey()
                            || start != candidate.start() && AABB.of(start.getBoundingBox()).intersects(area))
                        return Beardifier.EMPTY;
                }
            }
            return Beardifier.forStructuresInChunk(level.structureManager(), chunk);
        });
        // Vanilla adds the structure's density contribution after interpolating the noise.
        var ground = new DensityFunction.SinglePointContext(top.getX(), top.getY(), top.getZ());
        var above = new DensityFunction.SinglePointContext(top.getX(), top.getY() + 1, top.getZ());
        return adjustment != Beardifier.EMPTY
                && generator.getInterpolatedNoiseValue(source.randomState(), ground) + adjustment.compute(ground) > 0
                && generator.getInterpolatedNoiseValue(source.randomState(), above) + adjustment.compute(above) <= 0;
    }

    private boolean straightEdge(BlockPos top, net.minecraft.core.Direction outward) {
        for (int offset = -2; offset <= 2; offset++) {
            var p = top.relative(outward.getClockWise(), offset);
            var outside = p.relative(outward);
            if (!area.contains(p.getCenter()) || !level.hasChunkAt(outside)
                    || !soil(level.getBlockState(p)) || soil(level.getBlockState(p.above()))
                    || soil(level.getBlockState(outside)) || old.containsKey(outside)) return false;
        }
        return true;
    }

    private void terrain() {
        for (int x = (int) area.minX; x < area.maxX; x++) for (int z = (int) area.minZ; z < area.maxZ; z++) {
            var ground = new BlockPos(x, site.origin.getY(), z);
            int depth = 1;
            while (ground.getY() - depth >= area.minY) {
                var p = ground.below(depth);
                var state = level.getBlockState(p);
                if (support(p, state)) break;
                require(state.isAir() || old.containsKey(p) || vegetation.canClear(p, state),
                        "unsupported terrain " + state + " at " + p.toShortString());
                target.put(p, Blocks.DIRT.defaultBlockState());
                depth++;
            }
            require(ground.getY() - depth >= area.minY, "steep drop at " + ground.toShortString());
            if (force && level.getBlockState(ground).getBlock() instanceof FallingBlock)
                require(support(ground, level.getBlockState(ground)), "unsupported terrain at " + ground.toShortString());
            target.putIfAbsent(ground, Blocks.GRASS_BLOCK.defaultBlockState());
            for (int y = 1; y <= 25; y++) {
                var p = ground.above(y);
                var s = level.getBlockState(p);
                if (s.isAir() || old.containsKey(p)) continue;
                if (force && s.getBlock() instanceof FallingBlock)
                    require(support(p, s), "unsupported terrain " + s + " at " + p.toShortString());
                require(y <= 5 && soil(s) || canForceSoil(p, s) || vegetation.canClear(p, s),
                        "protected terrain or construction " + s + " at " + p.toShortString());
                target.putIfAbsent(p, AIR);
            }
        }
    }

    private void protect(BlockPos pos, BlockState actual) {
        var entity = level.getBlockEntity(pos);
        require(old.containsKey(pos) && entity != null, "missing block entity at " + pos.toShortString());
        if (towerCannons.contains(pos)) return;
        if (entity instanceof BannerBlockEntity || entity instanceof BellBlockEntity || actual.is(Blocks.BARREL)) {
            var tag = originalTags.get(pos);
            BlockEntity original = tag == null && actual.is(Blocks.BARREL) && variant == Outposts.AIRFIELD
                    ? new BarrelBlockEntity(pos, actual)
                    : tag == null ? null : BlockEntity.loadStatic(pos, actual, tag.copy(), level.registryAccess());
            require(original != null && entity.saveWithoutMetadata(level.registryAccess()).equals(
                    original.saveWithoutMetadata(level.registryAccess())), "modified " + actual + " at " + pos.toShortString());
        }
        if (entity instanceof RandomizableContainerBlockEntity storage) {
            require(storage.getCustomName() == null, "named storage");
            if (vanilla && actual.is(Blocks.CHEST)) {
                require(pos.equals(lootSource) && actual == old.get(pos) && storage instanceof ChestBlockEntity
                        && ChestBlockEntity.getOpenCount(level, pos) == 0, "modified or active chest");
                var loot = towerLoot((ChestBlockEntity) storage, level.registryAccess());
                if (loot != null) tags.put(site.at(25, 16, 6), loot);
            } else {
                require(actual.is(Blocks.BARREL) && storage.getLootTable() == null && storage.isEmpty(), "storage in use");
            }
        } else require(entity instanceof BellBlockEntity || entity instanceof BannerBlockEntity
                || actual.is(Blocks.DAYLIGHT_DETECTOR) && old.get(pos).getValue(DaylightDetectorBlock.INVERTED)
                == actual.getValue(DaylightDetectorBlock.INVERTED), "protected " + actual + " at " + pos.toShortString());
    }

    private static CompoundTag towerLoot(ChestBlockEntity chest, HolderLookup.Provider registries) {
        // Inventory access can unpack loot. Components expose the underlying slots without rolling it.
        require(ItemContainerContents.EMPTY.equals(chest.collectComponents().get(DataComponents.CONTAINER)),
                "storage in use");
        var expected = new ChestBlockEntity(chest.getBlockPos(), chest.getBlockState());
        var table = chest.getLootTable();
        if (table != null) {
            require(BuiltInLootTables.PILLAGER_OUTPOST.equals(table), "modified loot table");
            expected.setLootTable(table);
            expected.setLootTableSeed(chest.getLootTableSeed());
        }
        require(chest.saveWithoutMetadata(registries).equals(expected.saveWithoutMetadata(registries)),
                "modified chest data");
        return table == null ? null : chest.saveWithFullMetadata(registries);
    }

    private String fingerprint(boolean after) {
        var digest = com.google.common.hash.Hashing.sha256().newHasher();
        var states = new IdentityHashMap<BlockState, byte[]>();
        for (var p : BlockPos.betweenClosed(BlockPos.containing(area.minX, area.minY, area.minZ),
                BlockPos.containing(area.maxX - 1, area.maxY - 1, area.maxZ - 1))) {
            var replacement = after ? edits.get(p) : null;
            var state = replacement == null ? level.getBlockState(p) : replacement;
            // Daylight changes between writing the yard and loading it again.
            if (state.is(Blocks.DAYLIGHT_DETECTOR)) state = state.setValue(DaylightDetectorBlock.POWER, 0);
            if (state.is(Blocks.REDSTONE_LAMP)) state = state.setValue(RedstoneLampBlock.LIT, false);
            digest.putBytes(states.computeIfAbsent(state, s -> s.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            digest.putByte((byte) 0);
            if (!state.hasBlockEntity()) continue;
            var be = replacement == null ? level.getBlockEntity(p) : entities.get(p);
            if (replacement != null && be == null) be = ((EntityBlock) state.getBlock()).newBlockEntity(p.immutable(), state);
            require(be != null, "missing block entity at " + p.toShortString());
            digest.putString(be.saveWithoutMetadata(level.registryAccess()).toString(), java.nio.charset.StandardCharsets.UTF_8);
            digest.putByte((byte) 0);
        }
        return digest.hash().toString();
    }

    private CompoundTag readBackup() throws IOException {
        var root = NbtIo.readCompressed(backup, NbtAccounter.create(64L << 20));
        require(root.getLongOr("origin", Long.MIN_VALUE) == site.origin.asLong()
                && root.getLongOr("seed", ~level.getSeed()) == level.getSeed()
                && root.getIntOr("variant", -1) == variant && site.rotation.name().equals(root.getStringOr("rotation", ""))
                && root.contains("site") != vanilla && !root.getListOrEmpty("changes").isEmpty(),
                "backup conflict: legacy or incompatible journal, verify manually " + backup);
        return root;
    }

    private CompoundTag journal() {

        var root = new CompoundTag();
        var list = new ListTag();
        if (vanilla && area.minY < bounds(ORIGINAL_DEPTH).minY) root.putInt("depth", MAX_DEPTH);
        root.putLong("origin", site.origin.asLong());
        root.putLong("seed", level.getSeed());
        root.putInt("variant", variant);
        root.putString("rotation", site.rotation.name());
        root.putString("beforeHash", fingerprint(false));
        root.putString("afterHash", fingerprint(true));
        for (var p : new TreeSet<>(edits.keySet())) {
            var entry = new CompoundTag();
            entry.putLong("pos", p.asLong());
            entry.put("before", NbtUtils.writeBlockState(level.getBlockState(p)));
            entry.put("after", NbtUtils.writeBlockState(edits.get(p)));
            var be = level.getBlockEntity(p);
            if (be != null) entry.put("entity", be.saveWithFullMetadata(level.registryAccess()));
            list.add(entry);
        }
        root.put("changes", list);
        if (!vanilla) root.put("site", Site.CODEC.encodeStart(NbtOps.INSTANCE, site).getOrThrow());
        return root;
    }

    CompoundTag save() throws IOException {
        return save(null);
    }

    private CompoundTag save(OutpostRelocation moves) throws IOException {
        var root = journal();
        if (moves != null) moves.writeJournal(root);
        Files.createDirectories(backup.getParent());
        // Compress before the synchronous write so each deflater buffer does not force a disk flush.
        var bytes = new java.io.ByteArrayOutputStream();
        NbtIo.writeCompressed(root, bytes);
        try (var out = Files.newOutputStream(backup, StandardOpenOption.CREATE_NEW, StandardOpenOption.SYNC)) {
            bytes.writeTo(out);
        }
        site.journalPresent = true;
        return root;
    }
}

