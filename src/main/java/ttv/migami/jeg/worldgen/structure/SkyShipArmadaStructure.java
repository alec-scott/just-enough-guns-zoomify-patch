package ttv.migami.jeg.worldgen.structure;

import com.mojang.serialization.MapCodec;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.LinkedHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePiecesBuilder;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.levelgen.structure.TemplateStructurePiece;
import net.minecraft.world.level.levelgen.structure.templatesystem.AlwaysTrueTest;
import net.minecraft.world.level.levelgen.structure.templatesystem.BlockIgnoreProcessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.BlockMatchTest;
import net.minecraft.world.level.levelgen.structure.templatesystem.ProcessorRule;
import net.minecraft.world.level.levelgen.structure.templatesystem.RuleProcessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.core.Vec3i;
import net.minecraft.world.phys.AABB;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.DifficultyInstance;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.entity.monster.phantom.TerrorPhantomGuardian;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.init.ModStructures;
import ttv.migami.jeg.util.LootUtils;
import net.minecraft.world.level.storage.loot.LootTable;
import ttv.migami.jeg.JustEnoughGuns;
import ttv.migami.jeg.event.MainThreadLevelActionScheduler;

public class SkyShipArmadaStructure extends Structure {
    public static final MapCodec<SkyShipArmadaStructure> CODEC = simpleCodec(SkyShipArmadaStructure::new);

    private static final Identifier TEMPLATE_LOCATION = Identifier.withDefaultNamespace("end_city/ship");
    private static final int MIN_SHIPS = 8;
    private static final int MAX_SHIPS = 12;
    private static final int MIN_RADIUS = 18;
    private static final int MAX_RADIUS = 30;
    private static final double MIN_SHIP_SPACING = 28.0D;
    private static final int MAX_HULL_OFFSET = 112;
    private static final int HEIGHT_OFFSET = 112;
    private static final int MIN_HEIGHT = 128;
    private static final int MAX_HEIGHT = 224;
    private static final int TERRAIN_SAMPLE_RADIUS = 40;
    private static final int TERRAIN_STEP = 8;
    private static final int MAX_TERRAIN_HEIGHT = 100;
    private static final int REQUIRED_LOOT_SHIPS_MIN = 2;
    private static final int REQUIRED_LOOT_SHIPS_MAX = 2;
    private static final int GUARDIAN_TETHER_RADIUS = 96;
    private static final Identifier LOOT_TABLE = Reference.id("chests/sky_ship_armada");
    private static final Identifier DAMAGED_LOOT_TABLE = Reference.id("chests/sky_ship_armada_damaged");
    private static final ResourceKey<LootTable> LOOT_TABLE_KEY = ResourceKey.create(Registries.LOOT_TABLE, LOOT_TABLE);
    private static final ResourceKey<LootTable> DAMAGED_LOOT_TABLE_KEY = ResourceKey.create(Registries.LOOT_TABLE, DAMAGED_LOOT_TABLE);

    public SkyShipArmadaStructure(StructureSettings settings) {
        super(settings);
    }

    @Override
    public Optional<Structure.GenerationStub> findGenerationPoint(GenerationContext context) {
        ChunkGenerator chunkGenerator = context.chunkGenerator();
        LevelHeightAccessor heightAccessor = context.heightAccessor();
        BlockPos chunkCenter = context.chunkPos().getMiddleBlockPosition(0);

        int maxTerrain = sampleTerrain(chunkGenerator, heightAccessor, chunkCenter, context);
        if (maxTerrain > MAX_TERRAIN_HEIGHT) {
            return Optional.empty();
        }

        int targetY = Math.max(MIN_HEIGHT, maxTerrain + HEIGHT_OFFSET);
        targetY = Math.min(targetY, MAX_HEIGHT);
        targetY = Math.min(targetY, chunkGenerator.getGenDepth() - 32);

        BlockPos anchor = new BlockPos(chunkCenter.getX(), targetY, chunkCenter.getZ());
        return Optional.of(new Structure.GenerationStub(anchor, builder -> generatePieces(builder, context, anchor)));
    }

    @Override
    public StructureType<?> type() {
        return ModStructures.SKY_SHIP_ARMADA.get();
    }

    private int sampleTerrain(ChunkGenerator generator, LevelHeightAccessor accessor, BlockPos origin, GenerationContext context) {
        int maxHeight = Integer.MIN_VALUE;
        int minHeight = Integer.MAX_VALUE;
        for (int dx = -TERRAIN_SAMPLE_RADIUS; dx <= TERRAIN_SAMPLE_RADIUS; dx += TERRAIN_STEP) {
            for (int dz = -TERRAIN_SAMPLE_RADIUS; dz <= TERRAIN_SAMPLE_RADIUS; dz += TERRAIN_STEP) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                int height = generator.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, accessor, context.randomState());
                if (height > maxHeight) {
                    maxHeight = height;
                }
                if (height < minHeight) {
                    minHeight = height;
                }
            }
        }
        if (maxHeight == Integer.MIN_VALUE) {
            return origin.getY();
        }

        if (maxHeight - minHeight > 20) {
            return MAX_TERRAIN_HEIGHT + 1;
        }

        return maxHeight;
    }

    private void generatePieces(StructurePiecesBuilder builder, GenerationContext context, BlockPos anchor) {
        RandomSource random = context.random();
        StructureTemplateManager templateManager = context.structureTemplateManager();

        int shipCount = Mth.nextInt(random, MIN_SHIPS, MAX_SHIPS);
        float baseAngle = random.nextFloat() * Mth.TWO_PI;

        int maxLootShips = Math.min(REQUIRED_LOOT_SHIPS_MAX, shipCount);
        int minLootShips = Math.min(REQUIRED_LOOT_SHIPS_MIN, shipCount);
        int lootShips = Mth.nextInt(random, minLootShips, maxLootShips);

        List<Boolean> lootAssignments = new ArrayList<>(shipCount);
        for (int i = 0; i < shipCount; i++) {
            lootAssignments.add(i < lootShips);
        }
        java.util.Collections.shuffle(lootAssignments, new java.util.Random(random.nextLong()));

        // Keep the original proposal stream independent of any hull repairs.
        List<SkyShipPiece> fleet = new ArrayList<>(shipCount);
        List<BlockPos> occupied = new ArrayList<>();
        for (int i = 0; i < shipCount; i++) {
            boolean hasLoot = lootAssignments.get(i);
            BlockPos shipPos = null;
            float angle = baseAngle + (float) (i * (2.0F * Math.PI / shipCount));

            for (int attempt = 0; attempt < 8 && shipPos == null; attempt++) {
                float attemptAngle = angle + (random.nextFloat() - 0.5F) * 0.8F;
                double distance = Mth.nextDouble(random, MIN_RADIUS + 4.0D, MAX_RADIUS + 8.0D);
                int offsetX = Mth.floor(Math.cos(attemptAngle) * distance);
                int offsetZ = Mth.floor(Math.sin(attemptAngle) * distance);
                BlockPos candidate = anchor.offset(offsetX, 0, offsetZ);
                if (!isTooClose(candidate, occupied)) {
                    shipPos = candidate;
                }
            }

            if (shipPos == null) {
                double fallbackDistance = MAX_RADIUS + 12.0D + i * 2.5D;
                int offsetX = Mth.floor(Math.cos(baseAngle + i) * fallbackDistance);
                int offsetZ = Mth.floor(Math.sin(baseAngle + i) * fallbackDistance);
                shipPos = anchor.offset(offsetX, 0, offsetZ);
            }

            occupied.add(shipPos);
            boolean damagedElytra = hasLoot;
            SkyShipPiece piece = new SkyShipPiece(templateManager, shipPos, Rotation.getRandom(random), damagedElytra, hasLoot);
            fleet.add(piece);
        }

        if (!fitFleet(fleet, anchor) && !fitGrid(fleet, anchor)) {
            JustEnoughGuns.LOGGER.warn("[SkyShipArmada] Cannot fit ship template safely at {}", anchor);
            return;
        }
        for (SkyShipPiece ship : fleet) {
            builder.addPiece(ship);
        }

        builder.addPiece(new GuardianSpawnPiece(anchor));
    }

    private static boolean fitFleet(List<SkyShipPiece> fleet, BlockPos anchor) {
        List<SkyShipPiece> placed = new ArrayList<>(fleet.size());
        List<SkyShipPiece> displaced = new ArrayList<>();
        for (SkyShipPiece ship : fleet) {
            if (!tryPlace(ship, anchor, placed, 0, 0)) {
                displaced.add(ship);
            }
        }
        for (SkyShipPiece ship : displaced) {
            boolean found = false;
            for (BlockPos step : BlockPos.spiralAround(BlockPos.ZERO, 16, Direction.EAST, Direction.SOUTH)) {
                if (tryPlace(ship, anchor, placed, step.getX() * 4, step.getZ() * 4)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                return false;
            }
        }
        return true;
    }

    private static boolean fitGrid(List<SkyShipPiece> fleet, BlockPos anchor) {
        // Stock hulls extend at most 14 from their centers, leaving origins at least 56 - 2*14 apart.
        List<SkyShipPiece> placed = new ArrayList<>(fleet.size());
        for (int i = 0; i < fleet.size(); i++) {
            SkyShipPiece ship = fleet.get(i);
            BlockPos center = ship.getBoundingBox().getCenter();
            int dx = anchor.getX() + (i % 4 * 56 - 84) - center.getX();
            int dz = anchor.getZ() + (i / 4 * 56 - 56) - center.getZ();
            if (!tryPlace(ship, anchor, placed, dx, dz)) {
                return false;
            }
        }
        return true;
    }

    private static boolean tryPlace(SkyShipPiece ship, BlockPos anchor, List<SkyShipPiece> placed, int dx, int dz) {
        BoundingBox bounds = ship.getBoundingBox().moved(dx, 0, dz);
        if (bounds.minX() < anchor.getX() - MAX_HULL_OFFSET || bounds.maxX() > anchor.getX() + MAX_HULL_OFFSET
                || bounds.minZ() < anchor.getZ() - MAX_HULL_OFFSET || bounds.maxZ() > anchor.getZ() + MAX_HULL_OFFSET) {
            return false;
        }
        BlockPos origin = ship.templatePosition().offset(dx, 0, dz);
        for (SkyShipPiece other : placed) {
            if (bounds.intersects(other.getBoundingBox())
                    || origin.distSqr(other.templatePosition()) < MIN_SHIP_SPACING * MIN_SHIP_SPACING) {
                return false;
            }
        }
        ship.move(dx, 0, dz);
        placed.add(ship);
        return true;
    }

    private boolean isTooClose(BlockPos candidate, List<BlockPos> occupied) {
        for (BlockPos pos : occupied) {
            if (pos.distSqr(candidate) < MIN_SHIP_SPACING * MIN_SHIP_SPACING) {
                return true;
            }
        }
        return false;
    }

    private static StructurePlaceSettings makeSettings(Rotation rotation) {
        return new StructurePlaceSettings()
                .setRotation(rotation)
                .setMirror(Mirror.NONE)
                .setRotationPivot(new BlockPos(0, 0, 0))
                .addProcessor(BlockIgnoreProcessor.STRUCTURE_BLOCK)
                .addProcessor(new RuleProcessor(List.of(
                        new ProcessorRule(new BlockMatchTest(Blocks.DRAGON_HEAD), AlwaysTrueTest.INSTANCE, Blocks.AIR.defaultBlockState()),
                        new ProcessorRule(new BlockMatchTest(Blocks.DRAGON_WALL_HEAD), AlwaysTrueTest.INSTANCE, Blocks.AIR.defaultBlockState())
                )))
                .setIgnoreEntities(true);
    }

    public static class SkyShipPiece extends TemplateStructurePiece {
        private static final String DAMAGE_FLAG = "DamagedElytra";
        private static final String LOOT_FLAG = "HasLoot";
        private final boolean damagedElytra;
        private final boolean hasLootChest;
        private final Set<BlockPos> elytraMarkers = new LinkedHashSet<>();

        public SkyShipPiece(StructureTemplateManager manager, BlockPos pos, Rotation rotation, boolean damagedElytra, boolean hasLootChest) {
            super(ModStructures.SKY_SHIP_ARMADA_PIECE.get(), 0, manager, TEMPLATE_LOCATION, TEMPLATE_LOCATION.toString(), makeSettings(rotation), pos);
            this.damagedElytra = damagedElytra;
            this.hasLootChest = hasLootChest;
            JustEnoughGuns.LOGGER.debug("[SkyShipArmada] Created ship piece at {} hasLoot={} damagedElytra={}", pos, hasLootChest, damagedElytra);
        }

        public SkyShipPiece(StructureTemplateManager manager, CompoundTag nbt) {
            super(ModStructures.SKY_SHIP_ARMADA_PIECE.get(), nbt, manager, location -> makeSettings(readRotation(nbt)));
            this.hasLootChest = nbt.getBoolean(LOOT_FLAG).orElse(true);
            this.damagedElytra = nbt.getBoolean(DAMAGE_FLAG).orElse(this.hasLootChest);
        }

        private static Rotation readRotation(CompoundTag nbt) {
            String name = nbt.getString("Rot").orElse("");
            for (Rotation rotation : Rotation.values()) {
                if (rotation.name().equals(name)) {
                    return rotation;
                }
            }
            return Rotation.NONE;
        }

        @Override
        public void postProcess(
            WorldGenLevel level,
            StructureManager manager,
            ChunkGenerator generator,
            RandomSource random,
            BoundingBox box,
            ChunkPos chunkPos,
            BlockPos blockPos
        ) {
            super.postProcess(level, manager, generator, random, box, chunkPos, blockPos);
            if (this.hasLootChest && this.damagedElytra) {
                placeDamagedElytra(level, random);
            }
            // Each chunk must agree on which third is missing before choosing sentry sites.
            int damage = hasLootChest ? -1 : RandomSource.create(Mth.getSeed(templatePosition)).nextInt(3);
            if (damage >= 0) {
                carveDamagedSections(level, box, damage);
            }
            placeSentries(level, box, random, damage);
        }

        @Override
        protected void handleDataMarker(String marker, BlockPos pos, ServerLevelAccessor level, RandomSource random, BoundingBox box) {
            if ("Chest".equals(marker)) {
                BlockPos chestPos = pos.below();
                if (!box.isInside(chestPos)) {
                    level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
                    return;
                }

                BlockState currentState = level.getBlockState(chestPos);
                if (!(currentState.getBlock() instanceof ChestBlock)) {
                    Direction facing = this.getRotation().rotate(Direction.NORTH);
                    BlockState chestState = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, facing);
                    level.setBlock(chestPos, chestState, 3);
                }

                if (!(level.getBlockEntity(chestPos) instanceof ChestBlockEntity)) {
                    BlockState chestState = level.getBlockState(chestPos);
                    var created = BlockEntityType.CHEST.create(chestPos, chestState);
                    if (created != null) {
                        level.getChunk(chestPos).setBlockEntity(created);
                    }
                }

                LootUtils.fillContainer(level, chestPos, hasLootChest ? LOOT_TABLE_KEY : DAMAGED_LOOT_TABLE_KEY, random);
                var blockEntity = level.getBlockEntity(chestPos);
                if (blockEntity instanceof net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity randomizable) {
                    ResourceKey<net.minecraft.world.level.storage.loot.LootTable> assigned = randomizable.getLootTable();
                    String lootId = assigned != null ? assigned.identifier().toString() : "none";
                    ttv.migami.jeg.JustEnoughGuns.LOGGER.debug("[SkyShipArmada] Chest {} lootTable={} seed={}", chestPos, lootId, randomizable.getLootTableSeed());
                } else if (blockEntity instanceof net.minecraft.world.Container container) {
                    boolean empty = LootUtils.isContainerEmpty(container);
                    ttv.migami.jeg.JustEnoughGuns.LOGGER.debug("[SkyShipArmada] Chest {} filled empty={}", chestPos, empty);
                } else {
                    ttv.migami.jeg.JustEnoughGuns.LOGGER.debug("[SkyShipArmada] Chest {} has no container block entity", chestPos);
                }
            } else if ("Elytra".equals(marker)) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
                if (!hasLootChest) {
                    return;
                }
                this.elytraMarkers.add(pos.immutable());
                JustEnoughGuns.LOGGER.debug("[SkyShipArmada] Recorded Elytra marker {} (lootShip={} hasLoot={})", pos, this.damagedElytra, hasLootChest);
            }
        }

        private void placeSentries(ServerLevelAccessor level, BoundingBox box, RandomSource random, int damage) {
            // Two vanilla sentries are outside. Read the unrotated markers across the whole
            // template, then let only the chunk containing each interior site place it.
            for (var marker : template().filterBlocks(BlockPos.ZERO, new StructurePlaceSettings(), Blocks.STRUCTURE_BLOCK)) {
                if (marker.nbt() == null || !"Sentry".equals(marker.nbt().getString("metadata").orElse(""))) {
                    continue;
                }
                BlockPos site = sentrySite(marker.pos(), damage);
                if (site == null) {
                    continue;
                }
                BlockPos pos = sentryWorldPosition(site);
                if (box.isInside(pos) && boundingBox.isInside(pos) && isInteriorSpawnerPosition(level, pos)) {
                    placeGunnerSpawner(level, pos, random);
                }
            }
        }

        private BlockPos sentryWorldPosition(BlockPos site) {
            return StructureTemplate.calculateRelativePosition(placeSettings, site).offset(templatePosition);
        }

        private static BlockPos sentrySite(BlockPos marker, int damage) {
            if (marker.equals(new BlockPos(6, 4, 8))) {
                return damage == 0 ? new BlockPos(3, 6, 23) : marker;
            }
            if (marker.equals(new BlockPos(8, 6, 27))) {
                return damage == 2 ? new BlockPos(9, 6, 23) : new BlockPos(6, 3, 17);
            }
            if (marker.equals(new BlockPos(4, 11, 27))) {
                return damage == 2 ? new BlockPos(3, 6, 23) : new BlockPos(4, 3, 12);
            }
            return null;
        }

        private void placeGunnerSpawner(ServerLevelAccessor level, BlockPos pos, RandomSource random) {
            BlockState state = Blocks.SPAWNER.defaultBlockState();
            if (!level.setBlock(pos, state, 18)) {
                return;
            }
            // Configure before attachment so generation never sends a level update or saves a default spawner.
            SpawnerBlockEntity spawner = new SpawnerBlockEntity(pos, state);
            long seed = random.nextLong();
            spawner.setEntityId(ModEntities.PHANTOM_GUNNER.get(), RandomSource.create(seed));
            if (level instanceof ServerLevel live) {
                live.setBlockEntity(spawner);
            } else {
                level.getChunk(pos).setBlockEntity(spawner);
            }

            ServerLevel server = level.getLevel();
            MainThreadLevelActionScheduler.scheduleNextTick(server, () -> {
                if (server.hasChunkAt(pos) && server.getBlockState(pos).is(Blocks.SPAWNER)) {
                    spawnImmediateGunner(server, pos, RandomSource.create(seed ^ 0x5deece66dL));
                }
            });
        }

        private void scheduleDamagedElytraFrame(ServerLevel serverLevel, BlockPos marker, Direction facing) {
            MainThreadLevelActionScheduler.scheduleNextTick(serverLevel, () -> spawnDamagedElytraFrame(serverLevel, marker, facing));
        }

        private void spawnDamagedElytraFrame(ServerLevel serverLevel, BlockPos marker, Direction facing) {
            if (!serverLevel.hasChunkAt(marker)) {
                return;
            }
            if (!serverLevel.getEntitiesOfClass(ItemFrame.class, new AABB(marker)).isEmpty()) {
                JustEnoughGuns.LOGGER.debug("[SkyShipArmada] Elytra marker {} already occupied by frame", marker);
                return;
            }
            ItemFrame frame = new ItemFrame(serverLevel, marker, facing);
            ItemStack stack = new ItemStack(Items.ELYTRA);
            int maxDamage = stack.getMaxDamage();
            stack.setDamageValue(maxDamage);
            frame.setItem(stack, false);
            serverLevel.addFreshEntity(frame);
            JustEnoughGuns.LOGGER.debug("[SkyShipArmada] Spawned broken Elytra frame at {}", marker);
        }

        private boolean isInteriorSpawnerPosition(ServerLevelAccessor level, BlockPos pos) {
            return level.getBlockState(pos).isAir()
                    && level.getBlockState(pos.above()).isAir()
                    && level.getBlockState(pos.above(2)).isAir()
                    && isHull(level.getBlockState(pos.below()))
                    && (isHull(level.getBlockState(pos.above(3))) || isHull(level.getBlockState(pos.above(4))));
        }

        private static boolean isHull(BlockState state) {
            return state.is(Blocks.PURPUR_BLOCK) || state.is(Blocks.PURPUR_PILLAR);
        }

        private void spawnImmediateGunner(ServerLevel level, BlockPos pos, RandomSource random) {
            if (!level.hasChunksAt(pos.offset(-2, 0, -2), pos.offset(2, 0, 2))) {
                return;
            }
            var gunner = ModEntities.PHANTOM_GUNNER.get().create(level, EntitySpawnReason.SPAWNER);
            if (gunner == null) {
                return;
            }
            double x = pos.getX() + 0.5D;
            double y = pos.getY() + 1.0D;
            double z = pos.getZ() + 0.5D;
            gunner.setPos(x, y, z);
            gunner.setYRot(random.nextFloat() * 360.0F);
            gunner.setPersistenceRequired();
            gunner.finalizeSpawn(level, level.getCurrentDifficultyAt(pos), EntitySpawnReason.SPAWNER, null);
            gunner.refreshDimensions();
            if (!level.noCollision(gunner)) {
                // Clear the cabin wall even after first-tick growth to 1.84 wide, staying over the spawner.
                Direction inward;
                if (pos.equals(sentryWorldPosition(new BlockPos(3, 6, 23)))) {
                    inward = getRotation().rotate(Direction.EAST);
                } else if (pos.equals(sentryWorldPosition(new BlockPos(9, 6, 23)))) {
                    inward = getRotation().rotate(Direction.WEST);
                } else {
                    return;
                }
                gunner.setPos(x + inward.getStepX() * 0.4375D, y, z + inward.getStepZ() * 0.4375D);
                if (!level.noCollision(gunner)) {
                    return;
                }
            }
            level.addFreshEntity(gunner);
        }

        private void placeDamagedElytra(ServerLevelAccessor level, RandomSource random) {
            if (this.elytraMarkers.isEmpty()) {
                return;
            }
            ServerLevel serverLevel = level.getLevel();
            Direction facing = this.getRotation().rotate(Direction.SOUTH);
            JustEnoughGuns.LOGGER.debug("[SkyShipArmada] Processing {} Elytra markers for ship {} (loot={})", this.elytraMarkers.size(), this.templatePosition, this.hasLootChest);
            for (BlockPos marker : this.elytraMarkers) {
                if (!this.boundingBox.isInside(marker)) {
                    JustEnoughGuns.LOGGER.debug("[SkyShipArmada] Skipping Elytra marker {} outside piece bounds", marker);
                    continue;
                }
                float removalRoll = random.nextFloat();
                boolean remove = removalRoll < 0.6F;
                JustEnoughGuns.LOGGER.debug("[SkyShipArmada] Elytra marker {} roll={} remove={}", marker, removalRoll, remove);
                if (remove) {
                    continue;
                }
                scheduleDamagedElytraFrame(serverLevel, marker.immutable(), facing);
            }
            this.elytraMarkers.clear();
        }

        @Override
        protected void addAdditionalSaveData(StructurePieceSerializationContext context, CompoundTag tag) {
            super.addAdditionalSaveData(context, tag);
            tag.putString("Rot", placeSettings.getRotation().name());
            tag.putBoolean(DAMAGE_FLAG, this.damagedElytra);
            tag.putBoolean(LOOT_FLAG, this.hasLootChest);
        }

        private void carveDamagedSections(ServerLevelAccessor level, BoundingBox box, int mode) {
            StructureTemplate template = this.template();
            Vec3i size = template.getSize();
            int length = size.getZ();
            int third = Math.max(1, length / 3);

            int startZ;
            int endZ;
            if (mode == 0) {
                startZ = 0;
                endZ = third;
            } else if (mode == 1) {
                startZ = length - third;
                endZ = length;
            } else {
                startZ = third;
                endZ = length - third;
            }

            for (int x = 0; x < size.getX(); x++) {
                for (int y = 0; y < size.getY(); y++) {
                    for (int z = startZ; z < endZ; z++) {
                        BlockPos relative = new BlockPos(x, y, z);
                        BlockPos worldPos = StructureTemplate.calculateRelativePosition(this.placeSettings, relative).offset(this.templatePosition);
                        if (box.isInside(worldPos)) {
                            level.setBlock(worldPos, Blocks.AIR.defaultBlockState(), 18);
                        }
                    }
                }
            }
        }
    }

    public static class GuardianSpawnPiece extends StructurePiece {
        private BlockPos spawnPos;

        public GuardianSpawnPiece(BlockPos pos) {
            super(ModStructures.SKY_SHIP_GUARDIAN_PIECE.get(), 0, new BoundingBox(pos));
            this.spawnPos = pos.immutable();
        }

        public GuardianSpawnPiece(CompoundTag tag) {
            super(ModStructures.SKY_SHIP_GUARDIAN_PIECE.get(), tag);
            int x = tag.getInt("SpawnX").orElse(0);
            int y = tag.getInt("SpawnY").orElse(0);
            int z = tag.getInt("SpawnZ").orElse(0);
            this.spawnPos = new BlockPos(x, y, z);
            this.boundingBox = new BoundingBox(this.spawnPos);
        }

        @Override
        protected void addAdditionalSaveData(StructurePieceSerializationContext context, CompoundTag tag) {
            tag.putInt("SpawnX", this.spawnPos.getX());
            tag.putInt("SpawnY", this.spawnPos.getY());
            tag.putInt("SpawnZ", this.spawnPos.getZ());
        }

        @Override
        public void postProcess(WorldGenLevel level, StructureManager manager, ChunkGenerator generator, RandomSource random, BoundingBox box, ChunkPos chunkPos, BlockPos pivot) {
            ServerLevel serverLevel = level.getLevel();
            BlockPos anchorBase = this.spawnPos.immutable();
            scheduleGuardianSpawn(serverLevel, anchorBase, positionSeed(anchorBase, random.nextLong()));
        }

        private void scheduleGuardianSpawn(ServerLevel serverLevel, BlockPos anchorBase, long spawnSeed) {
            scheduleGuardianSpawn(serverLevel, anchorBase, spawnSeed, 100);
        }

        private void scheduleGuardianSpawn(ServerLevel serverLevel, BlockPos anchorBase, long spawnSeed, int attemptsLeft) {
            MainThreadLevelActionScheduler.scheduleNextTick(serverLevel, () -> {
                if (!serverLevel.hasChunkAt(anchorBase)) {
                    if (attemptsLeft > 0) {
                        scheduleGuardianSpawn(serverLevel, anchorBase, spawnSeed, attemptsLeft - 1);
                    }
                    return;
                }
                spawnGuardian(serverLevel, anchorBase, spawnSeed);
            });
        }

        private void spawnGuardian(ServerLevel serverLevel, BlockPos anchorBase, long spawnSeed) {
            if (!serverLevel.hasChunkAt(anchorBase)) {
                return;
            }
            if (!serverLevel.getEntitiesOfClass(TerrorPhantomGuardian.class, new AABB(anchorBase).inflate(GUARDIAN_TETHER_RADIUS, 192.0D, GUARDIAN_TETHER_RADIUS)).isEmpty()) {
                return;
            }
            TerrorPhantomGuardian guardian = ModEntities.TERROR_PHANTOM_GUARDIAN.get().create(serverLevel, EntitySpawnReason.EVENT);
            if (guardian == null) {
                return;
            }
            int deckHeight = findDeckHeight(serverLevel, anchorBase);
            BlockPos deckAnchor = new BlockPos(anchorBase.getX(), deckHeight, anchorBase.getZ());
            BlockPos spawnAbove = deckAnchor.above(14);
            RandomSource spawnRandom = RandomSource.create(spawnSeed);
            guardian.setPos(spawnAbove.getX() + 0.5D, spawnAbove.getY(), spawnAbove.getZ() + 0.5D);
            guardian.setYRot(spawnRandom.nextFloat() * 360.0F);
            guardian.setXRot(0.0F);
            guardian.yRotO = guardian.getYRot();
            guardian.xRotO = guardian.getXRot();
            DifficultyInstance difficulty = new DifficultyInstance(serverLevel.getDifficulty(), serverLevel.getGameTime(), 0L, serverLevel.getMoonBrightness(spawnAbove));
            guardian.finalizeSpawn(serverLevel, difficulty, EntitySpawnReason.EVENT, null);
            guardian.initialiseDeckAnchor(deckAnchor, GUARDIAN_TETHER_RADIUS);
            serverLevel.addFreshEntity(guardian);
        }

        private int findDeckHeight(ServerLevel serverLevel, BlockPos base) {
            MutableBlockPos cursor = new MutableBlockPos();
            int minY = serverLevel.dimensionType().minY();
            int top = Math.min(minY + serverLevel.dimensionType().logicalHeight() - 1, base.getY() + 48);
            int bottom = Math.max(minY, base.getY() - 48);
            for (int y = top; y >= bottom; y--) {
                cursor.set(base.getX(), y, base.getZ());
                BlockState state = serverLevel.getBlockState(cursor);
                if (!state.isAir() && !state.getCollisionShape(serverLevel, cursor).isEmpty()) {
                    return y;
                }
            }
            return base.getY();
        }

        private static long positionSeed(BlockPos pos, long extraSeed) {
            return (pos.asLong() ^ 0x9e3779b97f4a7c15L) ^ extraSeed;
        }
    }
}
