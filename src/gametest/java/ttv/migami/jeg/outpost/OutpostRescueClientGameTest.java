package ttv.migami.jeg.outpost;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.animal.allay.Allay;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import net.minecraft.world.level.levelgen.structure.structures.MineshaftPieces;
import net.minecraft.world.level.levelgen.structure.structures.MineshaftStructure;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.outpost.OutpostUpgradeClientGameTest.Ruins;
import ttv.migami.jeg.outpost.OutpostUpgradeClientGameTest.Ruins.Fixture;

/**
 * Captive Allays, loose drops, underground overlap, eroded ground and idle cannons in ordinary conversions.
 * prepare, run and settle only need a ServerLevel, so a dedicated server can run them without a client.
 */
public final class OutpostRescueClientGameTest implements FabricClientGameTest {
    private static final String ALLAYS = "feature_cage_with_allays";
    private static final BlockPos CAGE = new BlockPos(20, 1, 3);
    /** Tower offsets where every upgraded yard places a solid block above ground. */
    private static final BlockPos PAD = new BlockPos(18, 1, 22), WALL = new BlockPos(4, 1, -11);
    private static final int COUNT = 20;

    private record Cage(BlockPos pos, Rotation rotation) {
        BlockPos at(int x, int y, int z) {
            return pos.offset(new BlockPos(x, y, z).rotate(rotation));
        }
    }

    private record Captive(Allay allay, UUID id, Vec3 from, float health) {
        static List<Captive> of(List<Allay> allays) {
            return allays.stream().map(a -> new Captive(a, a.getUUID(), a.position(), a.getHealth())).toList();
        }
    }

    private record Held(String scenario, Fixture fixture, Captive captive, AABB room) {}
    private static final List<Held> HELD = new ArrayList<>();

    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("difficulty peaceful");
            server.runOnServer(s -> prepare(s.overworld()));
            context.waitTicks(60);
            server.runOnServer(s -> run(s.overworld()));
            context.waitTicks(200);
            server.runOnServer(s -> settle(s.overworld()));
        }
    }

    private static BlockPos towerAt(int index) {
        return new BlockPos(1000 + 160 * index, -62, 8000);
    }

    private static void force(ServerLevel level, boolean on) {
        for (int i = 0; i < COUNT; i++) {
            var cp = ChunkPos.containing(towerAt(i));
            for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
                level.setChunkForced(cp.x() + x, cp.z() + z, on);
                if (on) level.getChunk(cp.x() + x, cp.z() + z);
            }
        }
    }

    static void prepare(ServerLevel level) {
        level.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.RANDOM_TICK_SPEED, 0, level.getServer());
        force(level, true);
    }

    static void run(ServerLevel level) {
        Ruins.FAILURES.clear();
        HELD.clear();
        int i = 0;
        for (var rotation : Rotation.values()) {
            scenario(level, i++, "template captives " + rotation, rotation, (l, f) -> {
                cage(l, f, ALLAYS, CAGE, Rotation.NONE);
                var captives = captives(l, f, 2);
                if (rescued(l, f, captives)) drift(l, f, captives.getFirst().allay);
            });
        }
        for (int variant = 1; variant <= Outposts.AIRFIELD; variant++) {
            int v = variant;
            scenario(level, i++, "captives in the " + Outposts.variantName(v) + " yard", Rotation.NONE, (l, f) -> {
                cage(l, f, ALLAYS, CAGE, Rotation.NONE);
                var captives = captives(l, f, 2);
                var found = OutpostUpgrade.discover(l, l.getChunkAt(f.tower()));
                var candidate = new OutpostUpgrade.Candidate(new Site(f.origin(), Rotation.NONE, Map.of(), false, 0, 0, v, Map.of()),
                        found.start(), found.tower());
                var preview = OutpostUpgrade.inspect(l, candidate, false);
                expect(preview.startsWith("Ready: " + Outposts.variantName(v)), "preview " + preview);
                unmoved(captives, "preview");
                var applied = OutpostUpgrade.inspect(l, candidate, true);
                expect(applied.startsWith("Upgraded: "), "apply " + applied);
                if (applied.startsWith("Upgraded: ")) caged(l, f, captives);
            });
        }
        scenario(level, i++, "two cages with loose drops", Rotation.NONE, (l, f) -> {
            cage(l, f, ALLAYS, CAGE, Rotation.NONE);
            cage(l, f, ALLAYS, new BlockPos(26, 1, -10), Rotation.CLOCKWISE_90);
            // The last drop lies on grass the upgrade leaves alone, where the first captive will stand.
            rescued(l, f, captives(l, f, 4), drop(l, f), orb(l, f), drop(l, local(yard(l, f), 16.5, 1, 23.5)));
        });
        scenario(level, i++, "twelve captives fit and thirteen are refused", Rotation.NONE, (l, f) -> {
            var cage = cage(l, f, ALLAYS, CAGE, Rotation.NONE);
            captives(l, f, 2);
            for (int k = 0; k < 10; k++) allay(l, cage.at(3 + k % 2, k / 4, 3 + k / 2 % 2));
            var extra = allay(l, cage.at(3, 0, 3));
            var all = captives(l, f, 13);
            refused(l, f, OutpostUpgrade.Code.PROTECTED, "too many captive Allays", all.stream().map(Captive::allay).toArray(Entity[]::new));
            extra.discard();
            rescued(l, f, all.stream().filter(c -> c.allay != extra).toList());
        });
        scenario(level, i++, "empty and open vanilla cages build no rescue cage", Rotation.NONE, (l, f) -> {
            var open2 = cage(l, f, "feature_cage2", CAGE, Rotation.NONE);
            var open1 = cage(l, f, "feature_cage1", new BlockPos(20, 1, 12), Rotation.NONE);
            cage(l, f, ALLAYS, new BlockPos(20, 1, -10), Rotation.NONE);
            captives(l, f, 2).forEach(c -> c.allay.discard());
            // The other two stock cages have no roof over the middle, so an Allay inside is free to leave.
            var visitors = Captive.of(List.of(allay(l, open2.at(3, 1, 3)), allay(l, open1.at(4, 1, 4))));
            Ruins.upgraded(l, f, Ruins.loot(l, f.source()));
            noCage(l, f);
            visitors.forEach(c -> untouched(l, c));
        });
        scenario(level, i++, "visitors to a broken cage are not captives", Rotation.NONE, (l, f) -> {
            var cage = cage(l, f, ALLAYS, CAGE, Rotation.NONE);
            var roofless = cage(l, f, ALLAYS, new BlockPos(20, 1, 12), Rotation.NONE);
            var visitors = captives(l, f, 4);
            preview(l, f, 4);
            // Both side rings of the second cage stay whole. Only its roof is open.
            for (int x = 3; x <= 4; x++) for (int z = 3; z <= 4; z++) {
                var roof = roofless.at(x, 3, z);
                if (!l.getBlockState(roof).is(Blocks.DARK_OAK_FENCE)) throw new AssertionError("fixture has no roof fence at " + roof);
                l.setBlock(roof, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
            preview(l, f, 2);
            var floor = cage.at(3, -1, 3);
            var ground = l.getBlockState(floor);
            l.setBlock(floor, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            preview(l, f, 0);
            l.setBlock(floor, ground, Block.UPDATE_CLIENTS);
            preview(l, f, 2);
            l.setBlock(cage.at(3, 0, 2), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            preview(l, f, 0);
            Ruins.upgraded(l, f, Ruins.loot(l, f.source()));
            noCage(l, f);
            visitors.forEach(c -> untouched(l, c));
        });
        scenario(level, i++, "player Allays alone build no rescue cage", Rotation.NONE, (l, f) -> {
            var cage = cage(l, f, ALLAYS, CAGE, Rotation.NONE);
            captives(l, f, 2).forEach(c -> c.allay.discard());
            var bystanders = bystanders(l, f, cage);
            Ruins.upgraded(l, f, Ruins.loot(l, f.source()));
            noCage(l, f);
            keptTraits(l, bystanders);
        });
        scenario(level, i++, "captives leave player and wild Allays behind", Rotation.NONE, (l, f) -> {
            var cage = cage(l, f, ALLAYS, CAGE, Rotation.NONE);
            var captives = captives(l, f, 2);
            occupants(l, f, captives);
            var bystanders = bystanders(l, f, cage);
            rescued(l, f, captives);
            keptTraits(l, bystanders);
        });
        scenario(level, i++, "registration recovery needs the captives in the cage", Rotation.NONE, (l, f) -> {
            cage(l, f, ALLAYS, CAGE, Rotation.NONE);
            var captives = captives(l, f, 2);
            if (!rescued(l, f, captives)) return;
            var sites = OutpostSites.get(l).all;
            var site = sites.remove(f.origin());
            try {
                var intact = OutpostUpgrade.evaluate(l, f.cp(), false);
                expect(intact.code() == OutpostUpgrade.Code.READY && intact.detail().contains("recover registration only"), "intact " + intact);
                var allay = captives.getFirst().allay;
                allay.setPos(captives.getFirst().from);
                var stray = OutpostUpgrade.evaluate(l, f.cp(), false);
                expect(stray.code() == OutpostUpgrade.Code.ERROR && stray.detail().contains("check Allay relocation"), "stray " + stray);
                // An Allay may hover right up to the bars, and stays there for the ticking check.
                allay.setPos(local(site, 15.75, 1.2, 24.5));
                var drifted = OutpostUpgrade.evaluate(l, f.cp(), false);
                expect(drifted.code() == OutpostUpgrade.Code.READY && drifted.detail().contains("recover registration only"),
                        "at the bars " + drifted);
                malformed(l, f, site);
            } finally {
                sites.put(f.origin(), site);
            }
        });
        scenario(level, i++, "ordinary upgrade relocates a drop and an orb", Rotation.NONE, (l, f) -> {
            var item = drop(l, f);
            var orb = orb(l, f);
            item.setThrower(orb);
            age(l, item, 1199);
            refused(l, f, OutpostUpgrade.Code.DEFERRED, "by minecraft:item", orb, item);
            age(l, item, 1200);
            var cow = Ruins.still(l, EntityType.COW, f.tower().offset(24, 1, 14));
            var stood = cow.position();
            Ruins.upgraded(l, f, Ruins.loot(l, f.source()), item, orb);
            relocated(l, f, item, orb);
            expect(item.getOwner() == orb && item.getAge() == 1200, "thrower or age lost");
            expect(cow.isAlive() && cow.position().equals(stood), "bystander cow moved");
        });
        scenario(level, i++, "claimed drops and placed entities still block, moving nothing", Rotation.NONE, (l, f) -> {
            var orb = orb(l, f);
            Map<String, Consumer<ItemEntity>> claims = new LinkedHashMap<>();
            claims.put("owned", e -> e.setTarget(UUID.randomUUID()));
            claims.put("thrown", e -> e.setThrower(orb));
            claims.put("older claimed drop", e -> {
                e.setThrower(orb);
                e.setTarget(UUID.randomUUID());
                age(l, e, 3800);
            });
            claims.put("never picked up", ItemEntity::setNeverPickUp);
            claims.put("named entity", e -> e.setCustomName(Component.literal("Display")));
            claims.put("named stack", e -> e.getItem().set(DataComponents.CUSTOM_NAME, Component.literal("Heirloom")));
            claims.forEach((why, claim) -> {
                var item = drop(l, f);
                claim.accept(item);
                Ruins.current = "claimed drop, " + why;
                refused(l, f, OutpostUpgrade.Code.DEFERRED, "by minecraft:item", orb, item);
                item.discard();
            });
            Ruins.current = "armor stand";
            var stand = EntityType.ARMOR_STAND.create(l, EntitySpawnReason.COMMAND);
            stand.setPos(Vec3.atBottomCenterOf(f.tower().offset(PAD)));
            l.addFreshEntity(stand);
            refused(l, f, OutpostUpgrade.Code.DEFERRED, "by minecraft:armor_stand", orb, stand);
        });
        scenario(level, i++, "distant mineshaft pieces pass, touching ones block", Rotation.NONE, OutpostRescueClientGameTest::overlap);
        scenario(level, i++, "bare eroded floor with a dry undercut", Rotation.NONE, OutpostRescueClientGameTest::erosion);
        scenario(level, i++, "generated cannons idle for a minute convert", Rotation.NONE, OutpostRescueClientGameTest::idleCannons);
        Ruins.current = "";
        expect(i == COUNT, "scenario count " + i);
        report("before ticking");
    }

    /** Call at least 100 ticks after run. The captives must have stayed in their room unharmed. */
    static void settle(ServerLevel level) {
        Ruins.FAILURES.clear();
        expect(!HELD.isEmpty(), "no captives were caged");
        for (var held : HELD) {
            Ruins.current = held.scenario + " after ticking";
            var c = held.captive;
            expect(c.allay.tickCount > 100, "Allay did not tick, count " + c.allay.tickCount);
            expect(c.allay.isAlive() && level.getEntity(c.id) == c.allay && c.allay.getHealth() >= c.health
                    && c.allay.getLastDamageSource() == null, "captive lost or hurt");
            var box = c.allay.getBoundingBox();
            expect(held.room.contains(box.getMinPosition()) && held.room.contains(box.getMaxPosition()) && level.noCollision(c.allay),
                    "captive left its cage at " + c.allay.position());
            var site = OutpostSites.get(level).all.get(held.fixture.origin());
            expect(site != null && OutpostAllayCage.recovered(level, site, Ruins.readJournal(level, held.fixture)),
                    "rescue record no longer valid with the captive at " + c.allay.position());
        }
        Ruins.current = "";
        force(level, false);
        report("after ticking");
    }

    private static void report(String when) {
        if (!Ruins.FAILURES.isEmpty()) throw new AssertionError("Outpost rescue " + when + ":\n" + String.join("\n", Ruins.FAILURES));
        org.slf4j.LoggerFactory.getLogger("jeg-gametest").info("RESCUE passed {} ({} scenarios, {} captives)", when, COUNT, HELD.size());
    }

    private static void scenario(ServerLevel level, int index, String name, Rotation rotation, Ruins.Body body) {
        Ruins.scenario(level, towerAt(index), name, false, rotation, body);
    }

    private static void expect(boolean ok, String message) {
        Ruins.expect(ok, message);
    }

    private static Structure structure(ServerLevel level, ResourceKey<Structure> key) {
        return level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getValue(key);
    }

    /** Saves and reloads the start, as a world does between generation and the upgrade. */
    private static StructureStart start(ServerLevel level, ChunkPos cp, Structure structure, List<StructurePiece> pieces) {
        var codec = StructurePieceSerializationContext.fromLevel(level);
        return StructureStart.loadStaticStart(codec, new StructureStart(structure, cp, 0, new PiecesContainer(pieces)).createTag(codec, cp),
                level.getSeed());
    }

    /** Places a vanilla feature with its template entities and records its piece in the outpost start. */
    private static Cage cage(ServerLevel level, Fixture f, String template, BlockPos offset, Rotation turn) {
        var outpost = structure(level, BuiltinStructures.PILLAGER_OUTPOST);
        var chunk = level.getChunkAt(f.tower());
        var pieces = new ArrayList<>(chunk.getStartForStructure(outpost).getPieces());
        var tower = (PoolElementStructurePiece) pieces.getFirst();
        var rotation = tower.getRotation().getRotated(turn);
        var pos = tower.getPosition().offset(offset.rotate(tower.getRotation()));
        var element = level.registryAccess().lookupOrThrow(Registries.TEMPLATE_POOL)
                .getValue(Identifier.withDefaultNamespace("pillager_outpost/features")).getTemplates().stream().map(p -> p.getFirst())
                .filter(e -> e instanceof SinglePoolElement single && single.getTemplateLocation() != null
                        && single.getTemplateLocation().toString().equals("minecraft:pillager_outpost/" + template)).findFirst().orElseThrow();
        var manager = level.getStructureManager();
        var box = element.getBoundingBox(manager, pos, rotation);
        if (!element.place(manager, level, level.structureManager(), level.getChunkSource().getGenerator(), pos, pos, rotation, box,
                level.getRandom(), JigsawStructure.DEFAULT_LIQUID_SETTINGS, false)) throw new AssertionError("could not place " + template);
        pieces.add(new PoolElementStructurePiece(manager, element, pos, 1, rotation, box, JigsawStructure.DEFAULT_LIQUID_SETTINGS));
        chunk.setStartForStructure(outpost, start(level, f.cp(), outpost, pieces));
        return new Cage(pos, rotation);
    }

    private static List<Captive> captives(ServerLevel level, Fixture f, int expected) {
        var found = level.getEntitiesOfClass(Allay.class,
                AABB.encapsulatingFullBlocks(f.tower().offset(-40, -2, -40), f.tower().offset(56, 40, 56)));
        if (found.size() != expected) throw new AssertionError("fixture has " + found.size() + " Allays, expected " + expected);
        return Captive.of(found);
    }

    private static Allay allay(ServerLevel level, BlockPos pos) {
        var allay = EntityType.ALLAY.create(level, EntitySpawnReason.COMMAND);
        allay.setPos(Vec3.atBottomCenterOf(pos));
        allay.setPersistenceRequired();
        level.addFreshEntity(allay);
        return allay;
    }

    private static List<Captive> bystanders(ServerLevel level, Fixture f, Cage cage) {
        var named = allay(level, cage.at(3, 0, 3));
        named.setCustomName(Component.literal("Pip"));
        var liked = allay(level, cage.at(3, 0, 4));
        liked.getBrain().setMemory(MemoryModuleType.LIKED_PLAYER, UUID.nameUUIDFromBytes(new byte[]{1}));
        var holding = allay(level, cage.at(3, 1, 3));
        holding.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.AMETHYST_SHARD));
        var leashed = allay(level, cage.at(3, 1, 4));
        leashed.setLeashedTo(Ruins.still(level, EntityType.COW, f.tower().offset(24, 1, 14)), false);
        // Open ground inside the 7x7 piece, outside its fence.
        var wild = allay(level, cage.at(0, 0, 0));
        // The other end of a lead. Moving only the holder would snap it.
        var leading = allay(level, cage.at(4, 1, 3));
        Ruins.still(level, EntityType.COW, f.tower().offset(24, 1, 14)).setLeashedTo(leading, false);
        return Captive.of(List.of(named, liked, holding, leashed, wild, leading));
    }

    private static void keptTraits(ServerLevel level, List<Captive> bystanders) {
        bystanders.forEach(c -> untouched(level, c));
        expect("Pip".equals(bystanders.get(0).allay.getName().getString()), "name lost");
        expect(bystanders.get(1).allay.getBrain().getMemory(MemoryModuleType.LIKED_PLAYER)
                .filter(UUID.nameUUIDFromBytes(new byte[]{1})::equals).isPresent(), "liked player lost");
        expect(bystanders.get(2).allay.getMainHandItem().is(Items.AMETHYST_SHARD), "held item lost");
        expect(bystanders.get(3).allay.isLeashed(), "leash lost");
        var led = Leashable.leashableLeashedTo(bystanders.get(5).allay);
        expect(led.size() == 1 && led.getFirst() instanceof Cow, "animal on the Allay's lead lost, now " + led);
    }

    private static void unmoved(List<Captive> captives, String when) {
        for (var c : captives)
            expect(c.allay.isAlive() && c.allay.position().equals(c.from), when + " moved an Allay to " + c.allay.position());
    }

    private static void untouched(ServerLevel level, Captive c) {
        expect(c.allay.isAlive() && level.getEntity(c.id) == c.allay && c.allay.getHealth() == c.health
                && c.allay.position().equals(c.from) && level.noCollision(c.allay), "bystander changed, now at " + c.allay.position());
    }

    private static boolean rescued(ServerLevel level, Fixture f, List<Captive> captives, Entity... drops) {
        var preview = OutpostUpgrade.evaluate(level, f.cp(), false);
        expect(preview.code() == OutpostUpgrade.Code.READY, "captive preview " + preview);
        unmoved(captives, "preview");
        // Also checks that preview writes nothing, and that a repeat after the upgrade changes nothing.
        Ruins.upgraded(level, f, Ruins.loot(level, f.source()), drops);
        if (!OutpostSites.get(level).all.containsKey(f.origin())) return false;
        caged(level, f, captives);
        if (drops.length > 0) relocated(level, f, drops);
        return true;
    }

    private static void caged(ServerLevel level, Fixture f, List<Captive> captives) {
        var journaled = new HashMap<UUID, List<Vec3>>();
        for (var tag : Ruins.readJournal(level, f).getListOrEmpty("allayMoves")) {
            var move = (CompoundTag) tag;
            journaled.put(UUID.fromString(move.getStringOr("uuid", "")), List.of(point(move, "from"), point(move, "to")));
        }
        var expected = new HashMap<UUID, List<Vec3>>();
        for (var c : captives) expected.put(c.id, List.of(c.from, c.allay.position()));
        expect(journaled.equals(expected), "journaled captives " + journaled + " expected " + expected);
        var room = room(level, captives.getFirst().allay.blockPosition());
        // Iron bars leave 7/16 of their own cell open on the inner side. Collision covers the logs and door.
        var reach = room.stream().map(AABB::new).reduce(AABB::minmax).orElseThrow().inflate(.4376, .001, .4376);
        for (var c : captives) {
            var a = c.allay;
            expect(a.isAlive() && level.getEntity(c.id) == a && a.getHealth() == c.health, "captive lost, replaced or hurt");
            expect(room.contains(a.blockPosition()) && level.noCollision(a), "captive not free inside the cage at " + a.position());
            expect(captives.stream().noneMatch(o -> o.allay != a && o.allay.getBoundingBox().intersects(a.getBoundingBox())), "captives overlap");
            HELD.add(new Held(Ruins.current, f, c, reach));
        }
        expect(level.getEntitiesOfClass(Allay.class, AABB.encapsulatingFullBlocks(f.tower().offset(-40, -2, -40), f.tower().offset(56, 40, 56)))
                .stream().filter(a -> room.contains(a.blockPosition())).count() == captives.size(), "extra Allay in the cage");
    }

    private static Vec3 point(CompoundTag move, String end) {
        return new Vec3(move.getDoubleOr(end + "X", Double.NaN), move.getDoubleOr(end + "Y", Double.NaN), move.getDoubleOr(end + "Z", Double.NaN));
    }

    /** Every open cell reachable from the start. It must be a small closed room with a wooden door a player can walk out of. */
    private static Set<BlockPos> room(ServerLevel level, BlockPos from) {
        var seen = new LinkedHashSet<>(Set.of(from));
        var queue = new ArrayDeque<>(seen);
        boolean exit = false;
        while (!queue.isEmpty() && seen.size() <= 64) {
            var p = queue.removeFirst();
            for (var dir : Direction.values()) {
                var next = p.relative(dir);
                var state = level.getBlockState(next);
                if (open(level, next)) {
                    if (seen.add(next)) queue.add(next);
                } else if (state.is(BlockTags.WOODEN_DOORS) && dir.getAxis().isHorizontal()
                        && state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER) {
                    var out = next.relative(dir);
                    exit |= open(level, out) && open(level, out.above()) && !open(level, out.below());
                }
            }
        }
        expect(seen.size() <= 64, "cage is not closed around " + from);
        expect(exit, "no usable wooden door from " + from);
        return seen;
    }

    private static boolean open(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
    }

    private static void noCage(ServerLevel level, Fixture f) {
        if (!Ruins.journal(level, f)) return;
        var journal = Ruins.readJournal(level, f);
        expect(!journal.contains("allayMoves"), "journaled captives without any");
        var site = OutpostSites.get(level).all.get(f.origin());
        // Journals from before rescue cages look the same and must stay recoverable.
        expect(OutpostAllayCage.recovered(level, site, journal), "journal without a rescue refused");
        for (var p : BlockPos.betweenClosed(site.at(15, 1, 22), site.at(17, 4, 27)))
            expect(level.getBlockState(p).isAir(), "rescue cage block without captives at " + p.toShortString());
    }

    /** The given reason for preview and apply, with no writes and every entity left where it was. */
    private static void refused(ServerLevel level, Fixture f, OutpostUpgrade.Code code, String reason, Entity... stay) {
        var from = java.util.Arrays.stream(stay).map(Entity::position).toList();
        long before = Ruins.snapshot(level, f);
        for (boolean apply : new boolean[]{false, true}) {
            var result = OutpostUpgrade.evaluate(level, f.cp(), apply);
            expect(result.code() == code && result.detail().endsWith(reason), "expected " + code + " " + reason + ", got " + result);
        }
        expect(Ruins.snapshot(level, f) == before && !Ruins.journal(level, f)
                && !OutpostSites.get(level).all.containsKey(f.origin()), "refused site was written");
        for (int k = 0; k < stay.length; k++)
            expect(stay[k].isAlive() && stay[k].position().equals(from.get(k)), "refused upgrade moved " + stay[k]);
    }

    private static Site yard(ServerLevel level, Fixture f) {
        return OutpostUpgrade.discover(level, level.getChunkAt(f.tower())).site();
    }

    /** A point in unrotated yard coordinates, where block (x, y, z) spans x to x + 1. */
    private static Vec3 local(Site site, double x, double y, double z) {
        var zero = site.at(0, 0, 0);
        var east = Vec3.atLowerCornerOf(site.at(1, 0, 0).subtract(zero));
        var south = Vec3.atLowerCornerOf(site.at(0, 0, 1).subtract(zero));
        return Vec3.atBottomCenterOf(zero).add(east.scale(x - .5)).add(south.scale(z - .5)).add(0, y, 0);
    }

    private static void preview(ServerLevel level, Fixture f, int captives) {
        var preview = OutpostUpgrade.evaluate(level, f.cp(), false);
        expect(preview.code() == OutpostUpgrade.Code.READY && (captives == 0 ? !preview.detail().contains("caged Allays=")
                        : preview.detail().contains("caged Allays=" + captives)),
                "expected " + captives + " captives, got " + preview);
    }

    /** Anything protected in the space of the new cage defers the upgrade, whether a block or a captive would land on it. */
    private static void occupants(ServerLevel level, Fixture f, List<Captive> captives) {
        var scenario = Ruins.current;
        var site = yard(level, f);
        var places = new LinkedHashMap<String, Vec3>();
        places.put("interior", local(site, 16.5, 1, 23.5));
        places.put("log wall", local(site, 17.5, 1, 23.5));
        places.put("door", local(site, 17.5, 1, 24.5));
        places.put("bars", local(site, 15.5, 1, 25.5));
        places.put("roof", local(site, 16.5, 4, 25.5));
        places.forEach((where, at) -> {
            Ruins.current = scenario + ", leashed cow in the " + where;
            var post = Ruins.still(level, EntityType.COW, f.tower().offset(24, 1, 14));
            var cow = Ruins.still(level, EntityType.COW, BlockPos.containing(at));
            cow.setPos(at);
            cow.setLeashedTo(post, false);
            occupied(level, f, captives, cow);
            expect(cow.getLeashHolder() == post, "lead lost");
            cow.removeLeash();
            cow.discard();
            post.discard();
            Ruins.current = scenario + ", armor stand in the " + where;
            var stand = EntityType.ARMOR_STAND.create(level, EntitySpawnReason.COMMAND);
            stand.setPos(at);
            level.addFreshEntity(stand);
            occupied(level, f, captives, stand);
            stand.discard();
        });
        Ruins.current = scenario;
    }

    private static void occupied(ServerLevel level, Fixture f, List<Captive> captives, Entity occupant) {
        refused(level, f, OutpostUpgrade.Code.DEFERRED, "occupied rescue cage",
                captives.getFirst().allay, captives.getLast().allay, occupant);
    }

    /** Recovery accepts an Allay anywhere inside the bars and nowhere outside them. */
    private static void drift(ServerLevel level, Fixture f, Allay allay) {
        var site = OutpostSites.get(level).all.get(f.origin());
        var journal = Ruins.readJournal(level, f);
        var home = allay.position();
        expect(OutpostAllayCage.recovered(level, site, journal), "fresh rescue refused");
        for (var at : List.of(local(site, 15.75, 1.2, 24.5), local(site, 16.5, 1.2, 22.75), local(site, 16.5, 1.2, 27.25),
                local(site, 17.25, 1.2, 26.5), local(site, 17.0 - allay.getBbWidth() / 2, 2.2, 24.5),
                // Both saved positions after 200 ticks, including simultaneous floor, log and bar contact.
                local(site, 16.825000002980232, 1, 27.262500002980232),
                local(site, 16.387641301782423, 1.2785052692727064, 26.01385339855551))) {
            allay.setPos(at);
            expect(level.noCollision(allay), "fixture Allay collides at " + at);
            expect(OutpostAllayCage.recovered(level, site, journal), "Interior Allay refused at " + at);
        }
        for (var at : List.of(local(site, 15.2, 1.2, 24.5), local(site, 16.5, 1.2, 22.2), local(site, 16.5, 1.2, 27.8),
                local(site, 17.8, 1.2, 26.5), local(site, 17.4, 1.2, 24.5), local(site, 17.4, 2.2, 24.5),
                local(site, 18.3, 1.2, 24.5), local(site, 16.5, 5.2, 24.5))) {
            allay.setPos(at);
            expect(level.noCollision(allay), "fixture Allay is not free outside the cage at " + at);
            expect(!OutpostAllayCage.recovered(level, site, journal), "Allay outside the cage accepted at " + at);
        }
        allay.setPos(home);
    }

    /** Damaged rescue records must be refused, never thrown on or taken for a conversion without captives. */
    private static void malformed(ServerLevel level, Fixture f, Site site) {
        var journal = Ruins.readJournal(level, f);
        expect(journal.getListOrEmpty("allayMoves").size() == 2 && OutpostAllayCage.recovered(level, site, journal), "intact record refused");
        Map<String, Consumer<CompoundTag>> damage = new LinkedHashMap<>();
        damage.put("record removed", t -> t.remove("allayMoves"));
        damage.put("every rescue key removed", t -> List.copyOf(t.keySet()).stream().filter(k -> k.startsWith("allay")).forEach(t::remove));
        damage.put("record emptied", t -> t.put("allayMoves", new ListTag()));
        damage.put("record of the wrong type", t -> t.putString("allayMoves", "none"));
        damage.put("entry of the wrong type", t -> {
            var list = new ListTag();
            list.add(StringTag.valueOf("none"));
            list.add(StringTag.valueOf("none"));
            t.put("allayMoves", list);
        });
        damage.put("second captive dropped", t -> t.getListOrEmpty("allayMoves").remove(1));
        damage.put("first captive listed twice", t -> move(t, 1).putString("uuid", move(t, 0).getStringOr("uuid", "")));
        damage.put("extra captive", t -> t.getListOrEmpty("allayMoves").add(move(t, 0).copy()));
        damage.put("unknown captive", t -> move(t, 1).putString("uuid", UUID.nameUUIDFromBytes(new byte[]{2}).toString()));
        damage.put("invalid UUID", t -> move(t, 1).putString("uuid", "none"));
        damage.put("missing UUID", t -> move(t, 1).remove("uuid"));
        damage.put("changed destination", t -> move(t, 1).putDouble("toX", move(t, 1).getDoubleOr("toX", 0) + 1));
        damage.put("missing destination", t -> move(t, 1).remove("toY"));
        damage.forEach((why, edit) -> {
            var damaged = journal.copy();
            edit.accept(damaged);
            if (damaged.equals(journal)) throw new AssertionError("fixture journal unchanged, " + why);
            try {
                expect(!OutpostAllayCage.recovered(level, site, damaged), "accepted a journal with " + why);
            } catch (RuntimeException e) {
                expect(false, "threw on a journal with " + why + ": " + e);
            }
        });
    }

    private static CompoundTag move(CompoundTag journal, int index) {
        return (CompoundTag) journal.getListOrEmpty("allayMoves").get(index);
    }

    private static void age(ServerLevel level, ItemEntity item, int ticks) {
        var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        item.saveWithoutId(out);
        var tag = out.buildResult();
        tag.putShort("Age", (short) ticks);
        item.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
        expect(item.getAge() == ticks, "fixture drop age");
    }

    private static ItemEntity drop(ServerLevel level, Fixture f) {
        return drop(level, Vec3.atBottomCenterOf(f.tower().offset(PAD)));
    }

    private static ItemEntity drop(ServerLevel level, Vec3 at) {
        var item = new ItemEntity(level, at.x, at.y, at.z, new ItemStack(Items.APPLE, 3));
        item.setDeltaMovement(Vec3.ZERO);
        level.addFreshEntity(item);
        return item;
    }

    private static ExperienceOrb orb(ServerLevel level, Fixture f) {
        var at = Vec3.atBottomCenterOf(f.tower().offset(WALL));
        var orb = new ExperienceOrb(level, at.x, at.y, at.z, 7);
        orb.setDeltaMovement(Vec3.ZERO);
        level.addFreshEntity(orb);
        return orb;
    }

    private static void relocated(ServerLevel level, Fixture f, Entity... drops) {
        var site = OutpostSites.get(level).all.get(f.origin());
        if (site == null) return;
        for (var pos : List.of(PAD, WALL)) expect(!open(level, f.tower().offset(pos)), "yard has no solid block at " + pos);
        for (var e : drops) {
            expect(e.isAlive() && level.getEntity(e.getUUID()) == e && !site.bounds().intersects(e.getBoundingBox())
                    && level.noCollision(e) && !open(level, e.blockPosition().below()), "drop lost or unsafe at " + e.position());
            expect(e instanceof ItemEntity item ? item.getItem().is(Items.APPLE) && item.getItem().getCount() == 3
                    : e instanceof ExperienceOrb orb && orb.getValue() == 7, "drop payload changed " + e);
        }
    }

    /** A saved mineshaft entrance is unused only when all three fields say so explicitly, with the saved types. */
    private static void entrances() {
        Ruins.current = "saved mineshaft entrance fields";
        var unused = new CompoundTag();
        unused.putBoolean("hasTunnel", false);
        unused.putInt("tunnelLen", 0);
        unused.putInt("floorAltitude", 0);
        expect(OutpostUpgradePlan.noExit(unused), "explicit unused entrance refused");
        Map<String, Consumer<CompoundTag>> damage = new LinkedHashMap<>();
        for (var fields : List.of(List.of("hasTunnel"), List.of("tunnelLen"), List.of("floorAltitude"),
                List.of("hasTunnel", "floorAltitude"), List.of("hasTunnel", "tunnelLen"), List.of("tunnelLen", "floorAltitude"),
                List.of("hasTunnel", "tunnelLen", "floorAltitude")))
            damage.put("missing " + fields, t -> fields.forEach(t::remove));
        // Nonzero values, then wrong types. Numeric ones still read as zero, so only the type can reject them.
        Map<String, List<Tag>> wrong = new LinkedHashMap<>();
        wrong.put("hasTunnel", List.of(ByteTag.valueOf((byte) 1), ByteTag.valueOf((byte) -1), IntTag.valueOf(0),
                LongTag.valueOf(0), StringTag.valueOf("false"), new ListTag(), new CompoundTag()));
        for (var length : List.of("tunnelLen", "floorAltitude"))
            wrong.put(length, List.of(IntTag.valueOf(1), IntTag.valueOf(-1), IntTag.valueOf(66), ByteTag.valueOf((byte) 0),
                    LongTag.valueOf(0), StringTag.valueOf("0"), new ListTag(), new CompoundTag()));
        wrong.forEach((field, values) -> values.forEach(value -> damage.put(
                field + " " + value.getClass().getSimpleName() + " " + value, t -> t.put(field, value))));
        damage.forEach((why, edit) -> {
            var damaged = unused.copy();
            edit.accept(damaged);
            if (damaged.equals(unused)) throw new AssertionError("fixture entrance unchanged, " + why);
            try {
                expect(!OutpostUpgradePlan.noExit(damaged), "accepted an entrance with " + why);
            } catch (RuntimeException e) {
                expect(false, "threw on an entrance with " + why + ": " + e);
            }
        });
    }

    private static void overlap(ServerLevel level, Fixture f) {
        entrances();
        var chunk = level.getChunkAt(f.tower());
        var starts = Map.copyOf(chunk.getAllStarts());
        var references = Map.copyOf(chunk.getAllReferences());
        var bounds = OutpostUpgrade.discover(level, chunk).site().bounds();
        int west = (int) bounds.minX, east = (int) bounds.maxX, z = f.tower().getZ();
        var far = List.of(new BoundingBox(west - 40, -60, z, west - 36, -58, z + 2), new BoundingBox(east + 36, -60, z, east + 40, -58, z + 2));
        var flush = new BoundingBox(west - 5, -60, z, west - 1, -58, z + 2);
        var touching = new BoundingBox(west - 4, -60, z, west, -58, z + 2);
        var mineshaft = structure(level, BuiltinStructures.MINESHAFT);
        var pyramid = structure(level, BuiltinStructures.DESERT_PYRAMID);
        Ruins.current = "mineshaft corridor one block inside the yard";
        shafts(level, f, mineshaft, far, touching);
        refused(level, f, OutpostUpgrade.Code.PROTECTED, "structure overlap");
        chunk.setAllReferences(references);
        chunk.setAllStarts(starts);
        // Only underground structures may span the yard.
        Ruins.current = "surface structure around the yard";
        shafts(level, f, pyramid, far, flush);
        refused(level, f, OutpostUpgrade.Code.PROTECTED, "structure overlap");
        chunk.setAllReferences(references);
        chunk.setAllStarts(starts);
        Ruins.current = "mineshaft corridors outside the yard";
        shafts(level, f, mineshaft, far, flush);
        Ruins.upgraded(level, f, Ruins.loot(level, f.source()));
    }

    private static void shafts(ServerLevel level, Fixture f, Structure structure, List<BoundingBox> far, BoundingBox near) {
        var pieces = new ArrayList<StructurePiece>();
        for (var box : List.of(far.getFirst(), far.getLast(), near))
            pieces.add(new MineshaftPieces.MineShaftCorridor(0, level.getRandom(), box, Direction.EAST, MineshaftStructure.Type.NORMAL));
        var start = start(level, f.cp(), structure, pieces);
        var chunk = level.getChunkAt(f.tower());
        if (!AABB.of(start.getBoundingBox()).intersects(OutpostUpgrade.discover(level, chunk).site().bounds()))
            throw new AssertionError("fixture structure does not span the yard");
        chunk.setStartForStructure(structure, start);
        chunk.addReferenceForStructure(structure, f.cp().pack());
    }

    private static void erosion(ServerLevel level, Fixture f) {
        var corner = f.tower().offset(-6, 0, 8);
        var dirt = Blocks.DIRT.defaultBlockState();
        var air = Blocks.AIR.defaultBlockState();
        for (var p : BlockPos.betweenClosed(corner.below(2), corner.offset(3, 0, 2))) level.setBlock(p, dirt, Block.UPDATE_CLIENTS);
        level.setBlock(corner.above(), Blocks.SHORT_GRASS.defaultBlockState(), Block.UPDATE_CLIENTS);
        var hole = corner.offset(1, 0, 1);
        var undercut = hole.east().below();
        for (var p : List.of(hole, hole.below(), undercut)) level.setBlock(p, air, Block.UPDATE_CLIENTS);
        level.setBlock(hole.below(), Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
        Ruins.protectedSite(level, f, "water in the hole");
        level.setBlock(hole.below(), air, Block.UPDATE_CLIENTS);
        var pillar = corner.offset(3, 1, 2);
        level.setBlock(pillar, dirt, Block.UPDATE_CLIENTS);
        level.setBlock(pillar.above(), dirt, Block.UPDATE_CLIENTS);
        Ruins.protectedSite(level, f, "dirt pillar on the bare floor");
        level.setBlock(pillar.above(), air, Block.UPDATE_CLIENTS);
        level.setBlock(pillar, air, Block.UPDATE_CLIENTS);
        Ruins.upgraded(level, f, Ruins.loot(level, f.source()));
        for (var p : List.of(hole, hole.below(), undercut)) expect(!open(level, p), "hole not filled at " + p.toShortString());
    }

    private static void idleCannons(ServerLevel level, Fixture f) {
        if (!Ruins.generateCannons(level, f)) return;
        var data = (ServerLevelData) level.getLevelData();
        long clock = level.getGameTime();
        // A fresh test world is younger than the idle time. No tick runs before the clock is put back.
        data.setGameTime(Math.max(clock, 5000));
        try {
            long now = level.getGameTime();
            for (long fired : new long[]{now, now - 1199, now + 1, -5})
                Ruins.alteredCannon(level, f, "cannon fired at " + (fired - now), null, t -> t.putLong("LastFireTime", fired));
            for (var slot : Ruins.CANNON_SLOTS)
                Ruins.retag(level, f.tower().offset(slot), t -> t.putLong("LastFireTime", now - 1200));
            var original = Ruins.cannonData(level, f);
            for (var tag : original.values()) expect(tag.getLongOr("LastFireTime", 0) == now - 1200, "fixture shot time lost " + tag);
            Ruins.alteredCannon(level, f, "idle cannon with a player's name", null, t -> {
                var components = new CompoundTag();
                components.putString("minecraft:custom_name", "Old Bess");
                t.put("components", components);
            });
            Ruins.upgraded(level, f, Ruins.loot(level, f.source()));
            Ruins.cannonsConverted(level, f, original);
        } finally {
            data.setGameTime(clock);
        }
    }
}
