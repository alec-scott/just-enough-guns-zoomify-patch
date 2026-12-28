package ttv.migami.jeg.init;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.Config;
import ttv.migami.jeg.event.FactionEventTicker;
import ttv.migami.jeg.faction.Faction;
import ttv.migami.jeg.faction.FactionSpawnHelper;
import ttv.migami.jeg.faction.GunnerManager;
import ttv.migami.jeg.faction.patrol.PatrolEncounterManager;
import ttv.migami.jeg.network.NetworkHandler;

public final class ModCommands {
    private static final SuggestionProvider<CommandSourceStack> FACTION_SUGGESTIONS = (context, builder) -> {
        List<String> factionConfigs = GunnerManager.getConfigFactions();
        for (String factionConfig : factionConfigs) {
            String factionName = factionConfig.split("\\|")[0];
            builder.suggest(factionName);
        }
        return builder.buildFuture();
    };
    private static final SuggestionProvider<CommandSourceStack> GUNNER_TYPE_SUGGESTIONS = (context, builder) -> {
        for (String type : Config.gunnerGrowthTypes()) {
            builder.suggest(type);
        }
        return builder.buildFuture();
    };
    private static final SuggestionProvider<CommandSourceStack> GUNNER_GROWTH_SETTING_SUGGESTIONS = (context, builder) -> {
        for (String setting : Config.gunnerGrowthSettings()) {
            builder.suggest(setting);
        }
        return builder.buildFuture();
    };
    private static final SuggestionProvider<CommandSourceStack> BLOCK_ID_SUGGESTIONS = (context, builder) -> {
        String remaining = builder.getRemainingLowerCase();
        for (var block : BuiltInRegistries.BLOCK) {
            String blockId = BuiltInRegistries.BLOCK.getKey(block).toString();
            if (blockId.startsWith(remaining)) {
                builder.suggest(blockId);
            }
        }
        return builder.buildFuture();
    };

    private ModCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(
                Commands.literal("justEnoughGuns")
                        .then(unlockGunRecipesCommand())
                        .then(spawnPatrolCommand())
                        .then(simulatePatrolCommand())
                        .then(configCommand())
                        .then(fireMissionCommand()));
    }

    /** A fire mission by coordinates, for the gun the player is crewing (the howitzer, the PLZ-05). */
    private static LiteralArgumentBuilder<CommandSourceStack> fireMissionCommand() {
        return Commands.literal("firemission")
                .then(Commands.argument("x", IntegerArgumentType.integer())
                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                .executes(context -> {
                                    ServerPlayer player = context.getSource().getPlayerOrException();
                                    if (!(player.getVehicle() instanceof ttv.migami.jeg.vehicle.util.FireMissions.Gun gun)) {
                                        context.getSource().sendFailure(Component.translatable("message.jeg.howitzer.not_crewing"));
                                        return 0;
                                    }
                                    gun.setTargetByCoordinates(IntegerArgumentType.getInteger(context, "x"), IntegerArgumentType.getInteger(context, "z"));
                                    return 1;
                                })));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> unlockGunRecipesCommand() {
        return Commands.literal("unlockGunRecipes")
                .executes(context -> executeUnlockGunRecipes(context.getSource()));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> spawnPatrolCommand() {
        return Commands.literal("spawnPatrol")
                .then(Commands.argument("faction", StringArgumentType.string())
                        .suggests(FACTION_SUGGESTIONS)
                        .then(Commands.argument("size", IntegerArgumentType.integer(1, 20))
                                .then(Commands.argument("pos", Vec3Argument.vec3())
                                        .executes(context -> executeSpawnPatrol(
                                                context.getSource(),
                                                StringArgumentType.getString(context, "faction"),
                                                IntegerArgumentType.getInteger(context, "size"),
                                                Vec3Argument.getVec3(context, "pos"),
                                                true,
                                                10))
                                        .then(Commands.argument("forceGuns", BoolArgumentType.bool())
                                                .executes(context -> executeSpawnPatrol(
                                                        context.getSource(),
                                                        StringArgumentType.getString(context, "faction"),
                                                        IntegerArgumentType.getInteger(context, "size"),
                                                        Vec3Argument.getVec3(context, "pos"),
                                                        BoolArgumentType.getBool(context, "forceGuns"),
                                                        10))
                                                .then(Commands.argument("spawnRadius", IntegerArgumentType.integer(0, 16))
                                                        .executes(context -> executeSpawnPatrol(
                                                                context.getSource(),
                                                                StringArgumentType.getString(context, "faction"),
                                                                IntegerArgumentType.getInteger(context, "size"),
                                                                Vec3Argument.getVec3(context, "pos"),
                                                                BoolArgumentType.getBool(context, "forceGuns"),
                                                                IntegerArgumentType.getInteger(context, "spawnRadius"))))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> simulatePatrolCommand() {
        return Commands.literal("simulatePatrol")
                .then(Commands.argument("faction", StringArgumentType.string())
                        .suggests(FACTION_SUGGESTIONS)
                        .then(Commands.argument("size", IntegerArgumentType.integer(1, 20))
                                .then(Commands.argument("player", EntityArgument.player())
                                        .executes(context -> executeSimulatePatrol(
                                                context.getSource(),
                                                StringArgumentType.getString(context, "faction"),
                                                IntegerArgumentType.getInteger(context, "size"),
                                                EntityArgument.getPlayer(context, "player"),
                                                true))
                                        .then(Commands.argument("forceGuns", BoolArgumentType.bool())
                                                .executes(context -> executeSimulatePatrol(
                                                        context.getSource(),
                                                        StringArgumentType.getString(context, "faction"),
                                                        IntegerArgumentType.getInteger(context, "size"),
                                                        EntityArgument.getPlayer(context, "player"),
                                                        BoolArgumentType.getBool(context, "forceGuns")))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> configCommand() {
        return Commands.literal("config")
                .then(configUiCommand())
                .then(configPatrolCommand())
                .then(configMobCommand())
                .then(configCombatCommand())
                .then(configVehicleCommand());
    }

    private static LiteralArgumentBuilder<CommandSourceStack> configUiCommand() {
        return Commands.literal("ui")
                .then(configBooleanConfigCommand("crosshair", "ui.showCrosshair"))
                .then(configBooleanConfigCommand("hitFeedback", "ui.showHitFeedback"));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> configMobCommand() {
        return Commands.literal("mob")
                .then(configMobSpawnCommand())
                .then(configMobMechanismCommand());
    }

    private static LiteralArgumentBuilder<CommandSourceStack> configMobMechanismCommand() {
        return Commands.literal("mechanism")
                .then(configScaledMobChanceCommand("terror", "mob.mechanism.terrorPhantom.chance", "mob.mechanism.terrorPhantom.maxChance"))
                .then(configPhantomGunnerCommand());
    }

    private static LiteralArgumentBuilder<CommandSourceStack> configMobSpawnCommand() {
        return Commands.literal("spawn")
                .then(Commands.argument("type", StringArgumentType.word())
                        .suggests(GUNNER_TYPE_SUGGESTIONS)
                        .then(Commands.argument("setting", StringArgumentType.word())
                                .suggests(GUNNER_GROWTH_SETTING_SUGGESTIONS)
                                .executes(context -> executeGetGunnerGrowthConfig(
                                        context.getSource(),
                                        StringArgumentType.getString(context, "type"),
                                        StringArgumentType.getString(context, "setting")))
                                .then(Commands.argument("value", DoubleArgumentType.doubleArg(-1.0D, 5000.0D))
                                        .executes(context -> executeSetGunnerGrowthConfig(
                                                context.getSource(),
                                                StringArgumentType.getString(context, "type"),
                                                StringArgumentType.getString(context, "setting"),
                                                DoubleArgumentType.getDouble(context, "value"))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> configPatrolCommand() {
        return Commands.literal("patrol")
                .then(configBooleanConfigCommand("enabled", "patrol.enabled"))
                .then(configIntConfigCommand("intervalDays", "patrol.intervalDays", 0, 30))
                .then(configIntConfigCommand("minimumDays", "patrol.minimumDays", 0, 100))
                .then(configDoubleConfigCommand("spawnChance", "patrol.spawnChance"));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> configCombatCommand() {
        return Commands.literal("combat")
                .then(configBooleanConfigCommand("blockDamage", "combat.bulletBlockDestruction"))
                .then(configBooleanConfigCommand("magazineFeed", "combat.magazineFeed"))
                .then(configGunnerTerrainPlacementCommand())
                .then(configGunnerTerrainBreakCommand());
    }

    private static LiteralArgumentBuilder<CommandSourceStack> configVehicleCommand() {
        return Commands.literal("vehicle")
                .then(configBooleanConfigCommand("enabled", "vehicle.enabled"))
                .then(Commands.literal("enemySpawning")
                        .then(configBooleanConfigCommand("enabled", "vehicle.enemySpawning.enabled"))
                        .then(configIntConfigCommand("startDay", "vehicle.enemySpawning.startDay", 0, 5000))
                        .then(configDoubleConfigCommand("conversionChance", "vehicle.enemySpawning.conversionChance")))
                .then(Commands.literal("helicopter")
                        .then(configBooleanConfigCommand("weightyFlight", "vehicle.helicopter.weightyFlight"))
                        .then(configDoubleConfigCommand("weightMultiplier", "vehicle.helicopter.weightMultiplier", 0.5D, 2.0D))
                        .then(configDoubleConfigCommand("turnGrip", "vehicle.helicopter.turnGrip"))
                        .then(configDoubleConfigCommand("tiltSink", "vehicle.helicopter.tiltSink"))
                        .then(configBooleanConfigCommand("barrelRolls", "vehicle.helicopter.barrelRolls")));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> configScaledMobChanceCommand(String name, String chanceKey, String maxChanceKey) {
        return Commands.literal(name)
                .then(configDoubleConfigCommand("chance", chanceKey))
                .then(configDoubleConfigCommand("max", maxChanceKey));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> configPhantomGunnerCommand() {
        return Commands.literal("phantom")
                .then(configBooleanConfigCommand("deathExplosion", "mob.mechanism.phantomGunner.deathExplosion"));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> configDoubleConfigCommand(String name, String key) {
        return configDoubleConfigCommand(name, key, 0.0D, 1.0D);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> configDoubleConfigCommand(String name, String key, double min, double max) {
        return configValueCommand(name, key, DoubleArgumentType.doubleArg(min, max));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> configBooleanConfigCommand(String name, String key) {
        return configValueCommand(name, key, BoolArgumentType.bool());
    }

    private static LiteralArgumentBuilder<CommandSourceStack> configIntConfigCommand(String name, String key, int min, int max) {
        return configValueCommand(name, key, IntegerArgumentType.integer(min, max));
    }

    /** A setting: {@code name} alone reads {@code key}, with a value of the type the key holds it sets it. */
    private static LiteralArgumentBuilder<CommandSourceStack> configValueCommand(String name, String key, ArgumentType<?> type) {
        return Commands.literal(name)
                .executes(context -> executeGetConfig(context.getSource(), key))
                .then(Commands.argument("value", type)
                        .executes(context -> executeSetConfig(context.getSource(), key, context.getArgument("value", Object.class))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> configBlockIdConfigCommand(String name, String key) {
        return Commands.literal(name)
                .executes(context -> executeGetConfig(context.getSource(), key))
                .then(Commands.argument("value", StringArgumentType.greedyString())
                        .suggests(BLOCK_ID_SUGGESTIONS)
                        .executes(context -> executeSetBlockIdConfig(context.getSource(), key, StringArgumentType.getString(context, "value"))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> configGunnerTerrainPlacementCommand() {
        return Commands.literal("gunnerTerrainPlacement")
                .then(configBooleanConfigCommand("enabled", "combat.gunnerTerrainPlacement.enabled"))
                .then(configBlockIdConfigCommand("block", "combat.gunnerTerrainPlacement.block"));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> configGunnerTerrainBreakCommand() {
        return Commands.literal("gunnerTerrainBreak")
                .then(configIntConfigCommand("maxTier", "combat.gunnerTerrainBreak.maxTier", 0, 3));
    }

    private static int executeUnlockGunRecipes(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.translatable("commands.jeg.player_only"));
            return 0;
        }

        List<ResourceKey<Recipe<?>>> gunRecipeKeys = new ArrayList<>(ModItems.unlockGunRecipeKeys());

        if (gunRecipeKeys.isEmpty()) {
            source.sendFailure(Component.translatable("commands.jeg.no_recipes"));
            return 0;
        }

        player.awardRecipesByKey(gunRecipeKeys);
        source.sendSuccess(() -> Component.translatable("commands.jeg.recipes_unlocked", gunRecipeKeys.size()), false);
        return 1;
    }

    private static int executeGetConfig(CommandSourceStack source, String key) {
        Object value = Config.getConfigValue(key);
        source.sendSuccess(() -> Component.translatable("commands.jeg.config_value", key, value), false);
        return 1;
    }

    private static int executeGetGunnerGrowthConfig(CommandSourceStack source, String type, String setting) {
        try {
            String key = Config.gunnerGrowthCommandKey(type, setting);
            double value = (Double) Config.getConfigValue(key);
            source.sendSuccess(() -> Component.translatable("commands.jeg.config_value", key, value), false);
            return 1;
        } catch (IllegalArgumentException ex) {
            source.sendFailure(Component.literal(ex.getMessage()));
            return 0;
        }
    }

    private static int executeSetConfig(CommandSourceStack source, String key, Object value) {
        if (!source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) {
            source.sendFailure(Component.translatable("commands.jeg.no_permission"));
            return 0;
        }
        Object oldValue = Config.getConfigValue(key);
        Config.setConfigValue(key, value);
        Config.saveServerConfig();
        if (key.startsWith("ui.") || key.equals("combat.magazineFeed") || key.startsWith("vehicle.helicopter.")) {
            NetworkHandler.broadcastUiConfig(source.getServer());
        } else if (key.equals("patrol.intervalDays")) {
            FactionEventTicker.reschedulePatrolSpawner();
        }
        source.sendSuccess(() -> Component.translatable("commands.jeg.config_set", key, oldValue, value), true);
        return 1;
    }

    private static int executeSetBlockIdConfig(CommandSourceStack source, String key, String value) {
        if (!source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) {
            source.sendFailure(Component.translatable("commands.jeg.no_permission"));
            return 0;
        }
        try {
            String normalizedValue = Config.normalizeGunnerTerrainSupportBlockId(value);
            String oldValue = (String) Config.getConfigValue(key);
            Config.setConfigValue(key, normalizedValue);
            Config.saveServerConfig();
            source.sendSuccess(() -> Component.translatable("commands.jeg.config_set", key, oldValue, normalizedValue), true);
            return 1;
        } catch (IllegalArgumentException ex) {
            source.sendFailure(Component.literal(ex.getMessage()));
            return 0;
        }
    }

    private static int executeSetGunnerGrowthConfig(CommandSourceStack source, String type, String setting, double value) {
        if (!source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) {
            source.sendFailure(Component.translatable("commands.jeg.no_permission"));
            return 0;
        }
        try {
            String key = Config.gunnerGrowthCommandKey(type, setting);
            double oldValue = (Double) Config.getConfigValue(key);
            Config.setConfigValue(key, value);
            Config.saveServerConfig();
            source.sendSuccess(() -> Component.translatable("commands.jeg.config_set", key, oldValue, value), true);
            return 1;
        } catch (IllegalArgumentException ex) {
            source.sendFailure(Component.literal(ex.getMessage()));
            return 0;
        }
    }

    private static int executeSpawnPatrol(CommandSourceStack source, String factionName, int size, Vec3 pos, boolean forceGuns, int spread) {
        if (!source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) {
            source.sendFailure(Component.translatable("commands.jeg.no_permission"));
            return 0;
        }

        ServerLevel level = source.getLevel();
        if (level.getDifficulty() == Difficulty.PEACEFUL) {
            source.sendFailure(Component.translatable("commands.jeg.peaceful"));
            return 0;
        }

        Faction faction = GunnerManager.getInstance().getFactionByName(factionName);
        if (faction == null) {
            source.sendFailure(Component.translatable("commands.jeg.faction_missing", factionName));
            return 0;
        }

        BlockPos origin = BlockPos.containing(pos);
        BlockPos.MutableBlockPos spawnPos = origin.mutable();
        List<Mob> spawnedMobs = FactionSpawnHelper.spawnPatrol(level, faction, size, null, spawnPos, spread, forceGuns);
        int spawned = spawnedMobs.size();

        if (spawned <= 0) {
            source.sendFailure(Component.translatable("commands.jeg.no_patrol_spawned", FactionSpawnHelper.getLastPatrolDebug()));
            return 0;
        }

        PatrolEncounterManager.startEncounter(level, faction, origin, spawnedMobs);
        final int spawnedCount = spawned;
        source.sendSuccess(() -> Component.translatable("commands.jeg.spawned_patrol", factionName, spawnedCount), true);
        return 1;
    }

    private static int executeSimulatePatrol(CommandSourceStack source, String factionName, int size, Player player, boolean forceGuns) {
        if (!source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) {
            source.sendFailure(Component.translatable("commands.jeg.no_permission"));
            return 0;
        }

        ServerLevel level = source.getLevel();
        if (level.getDifficulty() == Difficulty.PEACEFUL) {
            source.sendFailure(Component.translatable("commands.jeg.peaceful"));
            return 0;
        }

        Faction faction = GunnerManager.getInstance().getFactionByName(factionName);
        if (faction == null) {
            source.sendFailure(Component.translatable("commands.jeg.faction_missing", factionName));
            return 0;
        }

        RandomSource random = RandomSource.create(player.getUUID().getLeastSignificantBits() ^ level.getGameTime() ^ player.blockPosition().asLong());
        BlockPos.MutableBlockPos center = player.blockPosition().mutable().move(
                (24 + random.nextInt(24)) * (random.nextBoolean() ? -1 : 1),
                0,
                (24 + random.nextInt(24)) * (random.nextBoolean() ? -1 : 1));

        Vec3 centerPos = new Vec3(center.getX() + 0.5D, center.getY(), center.getZ() + 0.5D);
        BlockPos origin = BlockPos.containing(centerPos);
        BlockPos.MutableBlockPos spawnPos = origin.mutable();
        List<Mob> spawnedMobs = FactionSpawnHelper.spawnPatrol(level, faction, size, player, spawnPos, 6, forceGuns);
        int spawned = spawnedMobs.size();

        if (spawned <= 0) {
            source.sendFailure(Component.translatable("commands.jeg.no_patrol_spawned", FactionSpawnHelper.getLastPatrolDebug()));
            return 0;
        }

        PatrolEncounterManager.startEncounter(level, faction, origin, spawnedMobs);
        final int spawnedCount = spawned;
        source.sendSuccess(() -> Component.translatable("commands.jeg.simulated_patrol", factionName, spawnedCount), true);
        return 1;
    }
}
