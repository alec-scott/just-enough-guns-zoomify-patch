package ttv.migami.jeg.outpost;

import java.util.Comparator;
import java.util.List;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.fabricmc.fabric.api.resource.v1.pack.PackActivationType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.FlakCannonEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public final class Outposts {
    static final int SCAN_INTERVAL = 10;
    private static final Identifier PACK = Reference.id("outposts");
    static final int COAST_BATTERY = -1;
    static final int AIRFIELD = 4;
    static final int POLAR = 5;
    static final int KASBAH = 6;
    static final int STOCKADE = 7;
    static final int CLIFF = 8;
    private static final BlockPos AIRFIELD_CORE = new BlockPos(16, 0, 32);
    private static final List<String> VARIANTS = List.of("legacy", "field", "depot", "highland", "airfield",
            "polar", "kasbah", "stockade", "cliff");
    private static final List<Identifier> YARDS = VARIANTS.stream()
            .map(name -> Reference.id("outpost/yard_" + (name.equals("legacy") ? "v1" : name))).toList();

    static Identifier regional(int variant) {
        return regional(variant, OutpostProfile.CURRENT);
    }

    static Identifier regional(int variant, int version) {
        // The unversioned IDs are saved in .36 structure pieces, including unfinished starts.
        String root = version == 1 ? "outpost/" : "outpost/v2/";
        if (version == 3 && variant >= 1 && variant <= STOCKADE) root = "outpost/v3/";
        if (variant == COAST_BATTERY) return Reference.id(root + "regional/coast_battery");
        return Reference.id(root + (variant == CLIFF ? "cliff/" : "regional/") + "yard_" + variantName(variant));
    }

    private Outposts() {}

    public static boolean reservedDriver(Pillager driver, VehicleEntity vehicle) {
        return OutpostDrivers.reserved(driver, vehicle);
    }

    public static void register() {
        OutpostGeneration.register();
        OutpostTickets.register();
        ResourceLoader.registerBuiltinPack(PACK, FabricLoader.getInstance().getModContainer(Reference.MOD_ID).orElseThrow(),
                Component.literal("JEG Pillager Outposts"), PackActivationType.DEFAULT_ENABLED);
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> {
            if (level.dimension() != Level.OVERWORLD) return;
            OutpostSites.get(level).centerLoaded(chunk.getPos(), true);
            discover(level, chunk, generated);
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            if (level.dimension() == Level.OVERWORLD) OutpostSites.get(level).centerLoaded(chunk.getPos(), false);
        });
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            if (level.getGameTime() % SCAN_INTERVAL != 0 || !enabled(level)) return;
            for (Site site : OutpostSites.get(level).loaded) {
                if (site.decorPending) OutpostScenery.install(level, site);
                if (site.variant == AIRFIELD) OutpostLookouts.tick(level, site);
            }
            OutpostGuards.tick(level);
        });
        OutpostUniform.register();
        OutpostGuards.registerDamageEvents();
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> {
            var demo = Commands.literal("demo").executes(ctx -> demo(ctx.getSource(), 1));
            for (int i = 1; i < CLIFF; i++) {
                int variant = i;
                demo.then(Commands.literal(VARIANTS.get(i)).executes(ctx -> demo(ctx.getSource(), variant)));
            }
            dispatcher.register(Commands.literal("jeg").then(Commands.literal("outpost")
                    .requires(source -> source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER))
                    .then(demo)
                    .then(Commands.literal("status").executes(ctx -> command(ctx.getSource(), "status")))
                    .then(Commands.literal("alert").executes(ctx -> command(ctx.getSource(), "alert")))));
        });
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            if (hand == InteractionHand.MAIN_HAND && world instanceof ServerLevel level && !player.isSpectator()
                    && level.getBlockState(hit.getBlockPos()).is(Blocks.BELL) && enabled(level)) {
                for (Site site : OutpostSites.get(level).all.values()) {
                    if (OutpostUpgrade.hold(level, site) != null) continue;
                    if (site.variant == CLIFF ? bell(level, site).equals(hit.getBlockPos())
                            : site.at(17, 1, 47).equals(hit.getBlockPos()) || site.at(20, 1, 47).equals(hit.getBlockPos())) {
                        OutpostGuards.alert(level, site);
                        player.sendOverlayMessage(Component.literal(OutpostGuards.status(level, site)));
                        break;
                    }
                }
            }
            return InteractionResult.PASS;
        });
    }

    public static @Nullable BlockPos guardOrigin(@Nullable Entity entity) {
        if (!(entity instanceof Pillager guard) || !(guard.level() instanceof ServerLevel level)) return null;
        Site site = OutpostSites.get(level).guards.get(guard.getUUID());
        if (site == null && guard.entityTags().contains(OutpostDefences.GUNNER))
            site = OutpostDefences.operatorSite(level, guard);
        return site == null ? null : site.origin;
    }

    public static boolean isGuard(Pillager guard) {
        return guard.entityTags().contains(OutpostGuards.MARK);
    }

    public static boolean canFireAt(Pillager guard, ServerPlayer player) {
        ServerLevel level = player.level();
        if (guard.level() != level || level.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) return false;
        for (Site site : OutpostSites.get(level).loaded) {
            if (site.homes.containsKey(guard.getUUID()))
                return OutpostGuards.inSight(level, site, guard, player);
        }
        return false;
    }

    /** Roof guns scan from their own ticking chunk, independently of the 112-block camp staffing radius. */
    public static void tickFlak(ServerLevel level, FlakCannonEntity gun) {
        var target = gun.orderedTarget();
        boolean scan = level.getGameTime() % SCAN_INTERVAL == 0;
        if (target == null && !scan) return;
        if (!canUseOutpostGun(level, gun)) {
            gun.cancelOrder();
            return;
        }
        if (target instanceof VehicleEntity ride
                && (gun.distanceToSqr(ride) > OutpostVehicles.FLAK_RANGE * OutpostVehicles.FLAK_RANGE
                || !OutpostVehicles.loadedBetween(level, gun.blockPosition(), ride.blockPosition())
                || !OutpostVehicles.hostileAircraft(level, gun, ride))) gun.cancelOrder();
        if (scan) OutpostVehicles.flak(level, gun);
    }

    public static boolean canUseOutpostGun(ServerLevel level, VehicleEntity gun) {
        return enabled(level) && level.getDifficulty() != net.minecraft.world.Difficulty.PEACEFUL
                && OutpostSites.get(level).owner(gun.getUUID()) != null;
    }

    static boolean enabled(ServerLevel level) {
        return level.dimension() == Level.OVERWORLD && level.getServer().getPackRepository()
                .getSelectedIds().contains(PACK.toString());
    }

    static String variantName(int variant) {
        return VARIANTS.get(variant);
    }

    private static void discover(ServerLevel level, LevelChunk chunk, boolean newlyGenerated) {
        if (chunk.getAllStarts().isEmpty() || !enabled(level)) return;
        var registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        for (var start : chunk.getAllStarts().values()) {
            if (!start.isValid() || !registry.getResourceKey(start.getStructure()).filter(BuiltinStructures.PILLAGER_OUTPOST::equals).isPresent()) continue;
            if (start.getPieces().getFirst() instanceof PoolElementStructurePiece pool
                    && pool.getElement() instanceof SinglePoolElement single) {
                int variant = YARDS.indexOf(single.getTemplateLocation());
                boolean regional = variant < 0;
                int version = 0;
                if (regional) {
                    for (int v = 1; v <= CLIFF && variant < 0; v++) {
                        int latest = v == CLIFF ? 2 : OutpostProfile.CURRENT;
                        for (int candidate = latest; candidate >= 1; candidate--) {
                            if (regional(v, candidate).equals(single.getTemplateLocation())) {
                                variant = v;
                                version = candidate;
                                break;
                            }
                        }
                    }
                    if (variant < 0) continue;
                }
                var rotation = pool.getRotation();
                var origin = pool.getPosition();
                if (variant == AIRFIELD) origin = origin.offset(AIRFIELD_CORE.rotate(rotation));
                var sites = OutpostSites.get(level);
                if (sites.all.containsKey(origin)) continue;
                var profile = !regional
                        ? OutpostProfile.LEGACY : OutpostGeneration.profile(level, start, pool, version);
                sites.register(level, origin, rotation, variant, newlyGenerated || regional, profile);
            }
        }
    }

    private static int command(CommandSourceStack source, String action) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        ServerLevel level = player.level();
        if (!enabled(level)) return fail(source, "Enable the jeg:outposts data pack in the Overworld first.");
        Site site = OutpostSites.get(level).all.values().stream()
                .filter(s -> s.center.closerThan(player.blockPosition(), s.variant == AIRFIELD || s.variant == CLIFF ? 80 : 65))
                .min(Comparator.comparingDouble(s -> s.center.distSqr(player.blockPosition()))).orElse(null);
        if (site == null) return fail(source, "No registered outpost nearby.");
        var hold = OutpostUpgrade.hold(level, site);
        if (hold != null) return fail(source, hold);
        if (action.equals("alert") && !OutpostGuards.alert(level, site)) return fail(source, OutpostGuards.status(level, site));
        source.sendSuccess(() -> Component.literal(OutpostGuards.status(level, site)), false);
        return 1;
    }

    private static int demo(CommandSourceStack source, int variant) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        ServerLevel level = player.level();
        if (!enabled(level)) return fail(source, "Enable the jeg:outposts data pack in the Overworld first.");
        var template = level.getStructureManager().get(regional(variant)).orElse(null);
        int width = variant == AIRFIELD ? 80 : 48;
        if (template == null || template.getSize().getX() != width || template.getSize().getZ() != width
                || template.getSize().getY() != 25) return fail(source, "Invalid or missing " + regional(variant) + " template.");
        BlockPos feet = player.blockPosition();
        BlockPos core = feet.offset(-24, -1, -64);
        BlockPos origin = variant == AIRFIELD ? core.subtract(AIRFIELD_CORE) : core;
        BlockPos end = origin.offset(width - 1, template.getSize().getY() - 1, width - 1);
        if (!player.onGround() || !level.getBlockState(feet.below()).is(Blocks.GRASS_BLOCK)
                || !level.isInWorldBounds(origin) || !level.isInWorldBounds(end)
                || !level.getWorldBorder().isWithinBounds(origin) || !level.getWorldBorder().isWithinBounds(end)
                || !level.hasChunksAt(origin, end)) return fail(source, "Stand on grass with the entire area to the north loaded and inside the border.");
        var sites = OutpostSites.get(level);
        var bounds = AABB.encapsulatingFullBlocks(origin, end);
        if (sites.all.values().stream().anyMatch(s -> s.center.closerThan(core.offset(24, 1, 24), 96)
                || s.bounds().intersects(bounds)))
            return fail(source, "Too close to a registered outpost.");
        if (!level.getEntities(player, bounds).isEmpty())
            return fail(source, "An entity occupies the yard. Find empty ground.");
        for (BlockPos pos : BlockPos.betweenClosed(origin, end)) {
            var state = level.getBlockState(pos);
            if (pos.getY() == origin.getY() ? !state.is(Blocks.GRASS_BLOCK) : !state.isAir())
                return fail(source, "Expected flat grass and clear air at " + pos.toShortString());
        }
        if (!template.placeInWorld(level, origin, origin, new StructurePlaceSettings().setIgnoreEntities(true),
                level.getRandom(), Block.UPDATE_CLIENTS)) return fail(source, "Could not place the outpost.");
        var chunks = level.getChunkSource();
        var terrain = new OutpostTerrain(chunks.getGenerator(), level, chunks.randomState());
        var profile = terrain.survey(core.offset(24, 1, 24),
                OutpostGeneration.site(level.getSeed(), core.getX(), core.getZ()), java.util.Optional.empty());
        Site site = sites.register(level, core, Rotation.NONE, variant, true, profile);
        site.manualFirearms = true;
        OutpostScenery.install(level, site);
        OutpostGuards.staff(level, site);
        source.sendSuccess(() -> Component.literal(OutpostGuards.status(level, site) + " | Ring the bell at "
                + bell(level, site).toShortString()), false);
        return 1;
    }

    private static int fail(CommandSourceStack source, String message) {
        source.sendFailure(Component.literal(message));
        return 0;
    }

    /** The alarm bell: (17,1,47) on widened yards, (20,1,47) on sites placed before them. Reads only loaded blocks. */
    static BlockPos bell(ServerLevel level, Site site) {
        if (site.variant == CLIFF) return site.at(43, 1, 70);
        BlockPos wide = site.at(17, 1, 47), old = site.at(20, 1, 47);
        if (level.isLoaded(old) && level.getBlockState(old).is(Blocks.BELL) && !(level.isLoaded(wide) && level.getBlockState(wide).is(Blocks.BELL)))
            return old;
        return wide;
    }
}
