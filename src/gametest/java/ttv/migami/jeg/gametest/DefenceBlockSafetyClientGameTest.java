package ttv.migami.jeg.gametest;

import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.vehicle.entity.AutoDefenceEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Order 2026-11-30-defence-blocks: the sentry's and the HPJ-11's rounds break no blocks, and no vehicle gun cuts a torch,
 * lantern, rail or other fixture. A lawn is laid out in front of each gun (grass, flowers, bushes, ferns and tall plants
 * on one hand; torches on the ground, on a fence and on a wall, a lantern, rails, redstone, a carpet and a candle on the
 * other), the blocks are counted, the gun fires at it, and they are counted again:
 * <ul>
 * <li>sentry and HPJ-11 on automatic, 20 s at a tough zombie beyond the lawn: every block is still there, the zombie hurt;</li>
 * <li>sentry and HPJ-11 manned, 5 s with the gun laid on a lantern at the lawn's end (the stop on a block): every block,
 *     the lantern too, is still there;</li>
 * <li>an AH-6's machine gun and a LAV-150's coax over the lawn: the fixtures all stand; the AH-6 still cuts plants.</li>
 * </ul>
 * A scene whose gun never fired is a failure of its own (a quiet gun would pass every count).
 */
public class DefenceBlockSafetyClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final int G = -60;
    /** The lawn: x -1..1, z 3..22 (the gun stands at z 0.5 and fires along +Z). */
    private static final int LAWN_Z0 = 3;
    private static final int LAWN_Z1 = 22;
    /** Blocks that are somebody's work; they must stand in every scene. */
    private static final Set<String> FIXTURES = Set.of("torch", "soul_torch", "redstone_torch", "wall_torch", "lantern", "rail",
            "redstone_wire", "white_carpet", "candle", "oak_fence", "oak_planks");
    private int vehicleId = -1;
    /** Ids of the rounds seen in flight this scene: the HPJ-11 and the helicopters are heard through a firing loop, so reports prove nothing. */
    private final java.util.Set<Integer> rounds = new HashSet<>();

    @Override
    public void runTest(ClientGameTestContext context) {
        context.runOnClient(mc -> mc.options.renderDistance().set(12));
        StringBuilder failures = new StringBuilder();
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            context.waitTicks(100);
            TestServerContext server = world.getServer();
            server.runCommand("gamemode survival @a");
            server.runCommand("difficulty normal");
            server.runCommand("time set midnight");
            server.runCommand("gamerule doDaylightCycle false");
            server.runCommand("gamerule doMobSpawning false");
            server.runCommand("effect give @a minecraft:resistance infinite 255 true");
            server.runCommand("forceload add -16 -16 16 48");

            // Automatic: a zombie too tough to die in 20 s, so the gun keeps firing through the whole window.
            this.automatic(context, server, "sentry", ModEntities.SENTRY.get(), "rifle_ammo", 2, failures);
            this.automatic(context, server, "hpj11", ModEntities.HPJ11.get(), "autocannon_shell", 6, failures);
            // Manned, laid on a lantern at the lawn's end (rounds stopping on a block), then the ordinary guns.
            this.manned(context, server, "sentry", ModEntities.SENTRY.get(), "rifle_ammo", 2, 0, 0, 5.0F, true, false, failures);
            this.manned(context, server, "hpj11", ModEntities.HPJ11.get(), "autocannon_shell", 6, 0, 0, 5.0F, true, false, failures);
            this.manned(context, server, "ah6", ModEntities.AH6.get(), "rifle_ammo", 1, 0, 0, 3.0F, false, true, failures);
            this.manned(context, server, "lav150-coax", ModEntities.LAV150.get(), "rifle_ammo", 1, 1, 0, 7.5F, false, false, failures);
        }
        if (failures.length() > 0) {
            LOG.error("[defence-blocks] FAILED:\n{}", failures);
            throw new AssertionError("Defence block safety:\n" + failures);
        }
        LOG.info("[defence-blocks] COMPLETE");
    }

    // ---- Scenes.

    private void automatic(ClientGameTestContext context, TestServerContext server, String label, EntityType<? extends VehicleEntity> type,
                           String ammo, int slots, StringBuilder failures) {
        this.reset(context, server, false);
        Map<String, Integer> before = this.census(server, false);
        server.runOnServer(s -> {
            VehicleEntity vehicle = type.create(s.overworld(), EntitySpawnReason.COMMAND);
            vehicle.snapTo(0.5D, G, 0.5D, 0.0F, 0.0F);
            vehicle.addEnergy(vehicle.maxVehicleEnergy());
            for (int slot = 0; slot < slots; slot++) {
                vehicle.vehicleInventory().setItem(slot, new ItemStack(ModItems.AMMO.get(Reference.id(ammo)).get(), 64));
            }
            s.overworld().addFreshEntity(vehicle);
            this.vehicleId = vehicle.getId();
        });
        int zombieId = server.computeOnServer(s -> {
            Zombie zombie = EntityType.ZOMBIE.create(s.overworld(), EntitySpawnReason.COMMAND);
            zombie.snapTo(0.5D, G, LAWN_Z1 + 2.5D, 180.0F, 0.0F);
            zombie.setNoAi(true);
            zombie.setPersistenceRequired();
            zombie.getAttribute(Attributes.MAX_HEALTH).setBaseValue(4000.0D);
            zombie.setHealth(4000.0F);
            s.overworld().addFreshEntity(zombie);
            return zombie.getId();
        });
        context.waitTicks(10);
        server.runOnServer(s -> ((AutoDefenceEntity) s.overworld().getEntity(this.vehicleId)).setAutomatic(true));
        this.rounds.clear();
        for (int tick = 0; tick < 400; tick++) {
            context.waitTick();
            this.sampleRounds(server);
            if (tick == 100) {
                context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
                context.takeScreenshot("defence_blocks_" + label + "_auto");
            }
        }
        int heard = this.rounds.size();
        float health = server.computeOnServer(s -> s.overworld().getEntity(zombieId) instanceof LivingEntity z ? z.getHealth() : 0.0F);
        Map<String, Integer> after = this.census(server, false);
        LOG.info("[defence-blocks] {} automatic: rounds seen {}, zombie {} / 4000; blocks before {} after {}", label, heard, health, before, after);
        if (heard <= 0) {
            failures.append(label).append(" automatic: it never fired\n");
        }
        if (!(health < 4000.0F)) {
            failures.append(label).append(" automatic: the zombie took no damage\n");
        }
        this.compare(label + " automatic", before, after, true, false, failures);
        this.cleanUp(server);
    }

    private void manned(ClientGameTestContext context, TestServerContext server, String label, EntityType<? extends VehicleEntity> type,
                        String ammo, int slots, int switches, int seat, float pitchDown, boolean lanternOnLine, boolean mustCutPlants,
                        StringBuilder failures) {
        this.reset(context, server, lanternOnLine);
        Map<String, Integer> before = this.census(server, !defenceLabel(label));
        server.runOnServer(s -> {
            VehicleEntity vehicle = type.create(s.overworld(), EntitySpawnReason.COMMAND);
            vehicle.snapTo(0.5D, G, 0.5D, 0.0F, 0.0F);
            vehicle.addEnergy(vehicle.maxVehicleEnergy());
            for (int slot = 0; slot < slots; slot++) {
                vehicle.vehicleInventory().setItem(slot, new ItemStack(ModItems.AMMO.get(Reference.id(ammo)).get(), 64));
            }
            s.overworld().addFreshEntity(vehicle);
            this.vehicleId = vehicle.getId();
        });
        context.waitTicks(10);
        server.runOnServer(s -> {
            boolean boarded = s.getPlayerList().getPlayers().get(0).startRiding(s.overworld().getEntity(this.vehicleId), true, true);
            if (!boarded) {
                throw new AssertionError(label + ": the crew must board");
            }
        });
        context.waitTicks(10);
        for (int i = 0; i < seat; i++) {
            context.getInput().pressKey(options -> KeyBindings.VEHICLE_CHANGE_SEAT);
            context.waitTicks(10);
        }
        for (int i = 0; i < switches; i++) {
            context.getInput().pressKey(options -> KeyBindings.VEHICLE_SWITCH_WEAPON);
            context.waitTicks(5);
        }
        context.getInput().pressKey(options -> KeyBindings.RELOAD);
        context.waitTicks(200);
        // Laid level along +Z, then down onto the lawn's far end.
        context.runOnClient(mc -> {
            mc.player.setYRot(0.0F);
            mc.player.setXRot(pitchDown);
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
        });
        context.waitTicks(40);
        this.rounds.clear();
        context.getInput().holdKey(options -> options.keyAttack);
        for (int tick = 0; tick < 100; tick++) {
            context.waitTick();
            this.sampleRounds(server);
            if (tick == 40) {
                context.takeScreenshot("defence_blocks_" + label + "_manned");
            }
        }
        context.getInput().releaseKey(options -> options.keyAttack);
        context.waitTicks(40);
        int heard = this.rounds.size();
        Map<String, Integer> after = this.census(server, !defenceLabel(label));
        LOG.info("[defence-blocks] {} manned: rounds seen {}; blocks before {} after {}", label, heard, before, after);
        if (heard <= 0) {
            failures.append(label).append(" manned: it never fired (SETUP)\n");
        }
        // A defence breaks nothing; an ordinary gun leaves every fixture, and the AH-6 still cuts plants.
        boolean defence = defenceLabel(label);
        this.compare(label + " manned", before, after, defence, mustCutPlants, failures);
        server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).stopRiding());
        this.cleanUp(server);
    }

    // ---- The lawn.

    /** Clears the lawn and its surroundings, lays it out again, puts the player behind the gun's place. */
    private void reset(ClientGameTestContext context, TestServerContext server, boolean lanternOnLine) {
        server.runCommand("kill @e[type=!player]");
        server.runCommand("tp @a 0.5 " + G + " -6.5 0 0");
        context.waitTicks(10);
        server.runOnServer(s -> this.layOut(s.overworld(), lanternOnLine));
        context.waitTicks(5);
    }

    private void layOut(ServerLevel level, boolean lanternOnLine) {
        for (int x = -4; x <= 5; x++) {
            for (int z = LAWN_Z0 - 1; z <= LAWN_Z1 + 6; z++) {
                for (int y = G; y <= G + 3; y++) {
                    level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 2);
                }
            }
        }
        BlockState[] lawn = {
                Blocks.SHORT_GRASS.defaultBlockState(), Blocks.POPPY.defaultBlockState(), Blocks.DANDELION.defaultBlockState(),
                Blocks.FERN.defaultBlockState(), Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, 3),
                Blocks.AZURE_BLUET.defaultBlockState(), Blocks.RED_TULIP.defaultBlockState(), Blocks.SHORT_GRASS.defaultBlockState()};
        for (int z = LAWN_Z0; z <= LAWN_Z1; z++) {
            for (int x = -1; x <= 1; x++) {
                int pick = Math.floorMod(x * 3 + z, lawn.length + 3);
                BlockPos pos = new BlockPos(x, G, z);
                if (pick < lawn.length) {
                    level.setBlock(pos, lawn[pick], 2);
                } else if (pick == lawn.length) {
                    DoublePlantBlock.placeAt(level, Blocks.TALL_GRASS.defaultBlockState(), pos, 2);
                } else if (pick == lawn.length + 1) {
                    DoublePlantBlock.placeAt(level, Blocks.ROSE_BUSH.defaultBlockState(), pos, 2);
                } else {
                    DoublePlantBlock.placeAt(level, Blocks.LARGE_FERN.defaultBlockState(), pos, 2);
                }
            }
        }
        // The fixtures, clear of the line down the middle where a lantern would stop the sentry's sight: a torch on the
        // ground, a soul and a redstone torch, one on a fence post, one on a wall, a lantern, rails, redstone, a carpet, a candle.
        level.setBlock(new BlockPos(-1, G, 5), Blocks.TORCH.defaultBlockState(), 2);
        level.setBlock(new BlockPos(1, G, 5), Blocks.SOUL_TORCH.defaultBlockState(), 2);
        level.setBlock(new BlockPos(0, G, 6), Blocks.REDSTONE_TORCH.defaultBlockState(), 2);
        level.setBlock(new BlockPos(1, G, 8), Blocks.OAK_FENCE.defaultBlockState(), 2);
        level.setBlock(new BlockPos(1, G + 1, 8), Blocks.TORCH.defaultBlockState(), 2);
        level.setBlock(new BlockPos(-2, G, 10), Blocks.OAK_PLANKS.defaultBlockState(), 2);
        level.setBlock(new BlockPos(-1, G, 10), Blocks.WALL_TORCH.defaultBlockState().setValue(WallTorchBlock.FACING, Direction.EAST), 2);
        level.setBlock(new BlockPos(1, G, 12), Blocks.LANTERN.defaultBlockState(), 2);
        level.setBlock(new BlockPos(-1, G, 14), Blocks.RAIL.defaultBlockState(), 2);
        level.setBlock(new BlockPos(-1, G, 15), Blocks.RAIL.defaultBlockState(), 2);
        level.setBlock(new BlockPos(1, G, 16), Blocks.REDSTONE_WIRE.defaultBlockState(), 2);
        level.setBlock(new BlockPos(1, G, 17), Blocks.REDSTONE_WIRE.defaultBlockState(), 2);
        level.setBlock(new BlockPos(0, G, 18), Blocks.WHITE_CARPET.defaultBlockState(), 2);
        level.setBlock(new BlockPos(1, G, 20), Blocks.CANDLE.defaultBlockState(), 2);
        if (lanternOnLine) {
            // The stop: a manned gun is laid on this, so every round that is not cut off on the way ends on it.
            level.setBlock(new BlockPos(0, G, LAWN_Z1 - 8), Blocks.LANTERN.defaultBlockState(), 2);
        }
    }

    // ---- Counting.

    /** Every block in the lawn's box, by name. */
    private boolean roundCanStopOn(BlockState state, int y) {
        String name = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        return Set.of("oak_fence", "oak_planks", "white_carpet", "candle", "wall_torch").contains(name) || name.equals("torch") && y == G + 1;
    }

    private static boolean defenceLabel(String label) {
        return label.equals("sentry") || label.equals("hpj11");
    }

    /** Adds the ids of the rounds in flight near the range to {@link #rounds}. */
    private void sampleRounds(TestServerContext server) {
        for (int id : server.computeOnServer(s -> s.overworld().getEntitiesOfClass(BulletEntity.class,
                new net.minecraft.world.phys.AABB(-40.0D, G - 20.0D, -20.0D, 40.0D, G + 40.0D, 60.0D)).stream().mapToInt(BulletEntity::getId).toArray())) {
            this.rounds.add(id);
        }
    }

    /**
     * Counts the blocks in the lawn's box. {@code skipLine}: for the ordinary guns leave out the fixtures a round can stop on
     * (the fence, planks, carpet, candle, the wall torch they hold, and the torch standing on the fence): a round that stops right
     * on a block follows the tier table (the Lead, 2026-12-01), which they are not safe from. What is left (ground torches, the
     * lantern, rails, redstone) is what cutting along the path would take, and must stand.
     */
    private Map<String, Integer> census(TestServerContext server, boolean skipLine) {
        return server.computeOnServer(s -> {
            Map<String, Integer> counts = new TreeMap<>();
            for (int x = -4; x <= 5; x++) {
                for (int z = LAWN_Z0 - 1; z <= LAWN_Z1 + 6; z++) {
                    for (int y = G; y <= G + 3; y++) {
                        BlockState state = s.overworld().getBlockState(new BlockPos(x, y, z));
                        if (!state.isAir() && !(skipLine && this.roundCanStopOn(state, y))) {
                            counts.merge(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath(), 1, Integer::sum);
                        }
                    }
                }
            }
            return counts;
        });
    }

    /**
     * Fixtures must always be as many as before. Plants must be as many too when {@code plantsAll}; when
     * {@code plantsMustDrop} some must be gone.
     */
    private void compare(String scene, Map<String, Integer> before, Map<String, Integer> after, boolean plantsAll, boolean plantsMustDrop,
                         StringBuilder failures) {
        int plantsBefore = 0;
        int plantsAfter = 0;
        for (Map.Entry<String, Integer> entry : before.entrySet()) {
            int now = after.getOrDefault(entry.getKey(), 0);
            if (FIXTURES.contains(entry.getKey())) {
                if (now != entry.getValue()) {
                    failures.append(String.format(Locale.ROOT, "%s: %s went %d -> %d%n", scene, entry.getKey(), entry.getValue(), now));
                }
            } else {
                plantsBefore += entry.getValue();
                plantsAfter += now;
                if (plantsAll && now != entry.getValue()) {
                    failures.append(String.format(Locale.ROOT, "%s: %s went %d -> %d%n", scene, entry.getKey(), entry.getValue(), now));
                }
            }
        }
        if (plantsMustDrop && plantsAfter >= plantsBefore) {
            failures.append(String.format(Locale.ROOT, "%s: the gun should still cut plants, %d -> %d%n", scene, plantsBefore, plantsAfter));
        }
    }

    private void cleanUp(TestServerContext server) {
        server.runOnServer(s -> {
            var vehicle = s.overworld().getEntity(this.vehicleId);
            if (vehicle != null) {
                vehicle.discard();
            }
        });
        server.runCommand("kill @e[type=!player]");
    }
}
