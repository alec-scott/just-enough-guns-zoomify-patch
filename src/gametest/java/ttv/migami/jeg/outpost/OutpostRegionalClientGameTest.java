package ttv.migami.jeg.outpost;

import com.mojang.serialization.JsonOps;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.monster.illager.Pillager;
import ttv.migami.jeg.vehicle.entity.Mk42Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.outpost.OutpostProfile.Battery;
import ttv.migami.jeg.outpost.OutpostSites.Site;

public final class OutpostRegionalClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    // Real locations found by the baseline probe (task 10b0c1b9): seed, outpost query, expected region, coast battery.
    private record Real(String seed, int chunkX, int chunkZ, BlockPos query, OutpostRegion region, BlockPos battery, Rotation rotation) {}

    private static final Real[] REAL = {
            new Real("2185847", -73, 646, new BlockPos(-1160, 72, 10328), OutpostRegion.SNOW, null, null),
            new Real("875137", -365, 1045, new BlockPos(-5832, 63, 16727), OutpostRegion.PLAINS, null, null),
            new Real("1268350", -116, -14, new BlockPos(-1848, 68, -216), OutpostRegion.SAVANNA, null, null),
            new Real("3365486", -402, 1997, new BlockPos(-6439, 104, 31959), OutpostRegion.JUNGLE, null, null),
            new Real("481924", 274, -537, new BlockPos(4391, 72, -8584), OutpostRegion.TAIGA,
                    new BlockPos(4338, 68, -8557), Rotation.NONE),
            new Real("875137", 131, -372, new BlockPos(2104, 104, -5944), OutpostRegion.MEADOW,
                    new BlockPos(2156, 70, -5986), Rotation.CLOCKWISE_180),
            // Inland negative control with vanilla marker: first outpost near spawn on the generation test's seed.
            new Real("481924", -51, 2, BlockPos.ZERO, null, null, null)
    };

    @Override
    public void runTest(ClientGameTestContext context) {
        pure();
        for (Real real : REAL) {
            TestWorldSave save;
            Saved before;
            try (var world = context.worldBuilder().setUseConsistentSettings(false)
                    .adjustSettings(ui -> ui.setSeed(real.seed())).create()) {
                save = world.getWorldSave();
                before = world.getServer().computeOnServer(s -> inspect(s.overworld(), real, null));
            }
            try (var world = save.open()) {
                var after = world.getServer().computeOnServer(s -> inspect(s.overworld(), real, before));
                check(before.equals(after), "changed across reopen " + before + " -> " + after);
                LOG.info("REGIONAL RELOADED {}", after);
                if (after.variant() == Outposts.CLIFF || after.profile().battery().isPresent())
                    approach(context, world.getServer(), after);
                if (after.variant() == Outposts.CLIFF)
                    OutpostCliffClientGameTest.dispatch(context, world.getServer(), after.origin());
            }
        }
        try (var world = context.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(ui -> ui.setSeed("1399421")).create()) {
            world.getServer().runOnServer(s -> {
                var level = s.overworld();
                var source = level.getChunkSource();
                var terrain = new OutpostTerrain(source.getGenerator(), level, source.randomState());
                var profile = terrain.survey(new BlockPos(-4840, 95, 24),
                        OutpostGeneration.site(level.getSeed(), -303, 2), Optional.empty());
                check(profile.region() == OutpostRegion.JUNGLE && profile.family() == 1, "jungle survey " + profile);
                var key = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getOrThrow(BuiltinStructures.PILLAGER_OUTPOST);
                var start = level.getChunk(-303, 2).getStartForStructure(key.value());
                check(start == null || !start.isValid(), "invalid generation point accepted");
                LOG.info("REGIONAL jungle selector only, no stored start at [-303,2]");
            });
        }
        try (var world = context.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(ui -> ui.setSeed("3627628")).create()) {
            world.getServer().runOnServer(s -> {
                var level = s.overworld();
                var key = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getOrThrow(BuiltinStructures.PILLAGER_OUTPOST);
                var start = level.getChunk(-378, 1761).getStartForStructure(key.value());
                check(start == null || !start.isValid(), "river veto lost");
                LOG.info("REGIONAL stream veto preserved");
            });
        }
        LOG.info("REGIONAL COMPLETE {} natural starts", REAL.length);
    }

    private static void approach(ClientGameTestContext context, TestServerContext server, Saved saved) {
        server.runCommand("gamemode creative @a");
        server.runCommand("difficulty normal");
        server.runCommand("gamerule spawn_mobs true");
        var center = server.computeOnServer(s -> OutpostSites.get(s.overworld()).all.get(saved.origin()).center);
        server.runCommand("forceload add " + (center.getX() - 80) + " " + (center.getZ() - 80)
                + " " + (center.getX() + 80) + " " + (center.getZ() + 80));
        var keys = saved.variant() == Outposts.CLIFF ? java.util.List.of("mk42_w", "mk42_e") : java.util.List.of("mk42_coast");
        server.runOnServer(s -> {
            var level = s.overworld();
            var site = OutpostSites.get(level).all.get(saved.origin());
            check(!site.staffed, "staffed before approach");
            var mount = OutpostDefences.mounts(site).stream().filter(m -> m.key().equals(keys.getFirst())).findFirst().orElseThrow();
            var pos = mount.pos(site).offset(new BlockPos(0, 0, 145).rotate(mount.rotation(site)));
            check(!center.closerThan(pos, 137), "inside normal staff radius");
            level.players().getFirst().teleportTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        });
        for (int tick = 0; tick < 640; tick += 20) {
            context.waitTicks(20);
            if (server.computeOnServer(s -> {
                var level = s.overworld();
                var site = OutpostSites.get(level).all.get(saved.origin());
                if (!site.staffed || !site.homes.values().containsAll(OutpostGuards.posts(site))) return false;
                for (var key : keys) {
                    var id = site.assets.get(key);
                    if (id == null || !(level.getEntity(id) instanceof Mk42Entity gun)
                            || !(gun.getControllingPassenger() instanceof Pillager p) || !p.isAlive()
                            || !p.entityTags().contains("jeg_outpost_gun:" + id)) return false;
                }
                LOG.info("REGIONAL first approach {} roster={} assets={} player={}", keys, site.homes.size(),
                        site.assets.keySet(), level.players().getFirst().blockPosition());
                return true;
            })) return;
        }
        server.runOnServer(s -> {
            var site = OutpostSites.get(s.overworld()).all.get(saved.origin());
            throw new AssertionError("first approach " + keys + " homes=" + site.homes + " assets=" + site.assets.keySet()
                    + " player=" + s.overworld().players().getFirst().blockPosition());
        });
    }

    private record Saved(BlockPos origin, Rotation rotation, int variant, OutpostProfile profile, String weapon) {}

    /** Selector, codec and persistence rules that need no world. */
    private static void pure() {
        var air = Blocks.AIR.defaultBlockState();
        var stone = Blocks.STONE.defaultBlockState();
        var water = Blocks.WATER.defaultBlockState();
        check(OutpostGeneration.supportDepth(i -> stone) == 0, "direct contact");
        check(OutpostGeneration.supportDepth(i -> i <= 6 ? air : stone) == 6, "six dry blocks");
        check(OutpostGeneration.supportDepth(i -> i <= 7 ? air : stone) < 0, "seven dry blocks");
        check(OutpostGeneration.supportDepth(i -> air) < 0, "unbounded cave");
        check(OutpostGeneration.supportDepth(i -> i == 1 ? water : stone) < 0, "wet contact");
        check(OutpostGeneration.supportDepth(i -> i <= 6 ? air : water) < 0, "wet bottom");
        check(OutpostGeneration.supportDepth(i -> i == 1 ? Blocks.TORCH.defaultBlockState() : stone) < 0, "non-solid contact");
        // Codec: every rotation round-trips with and without a battery; absent profile decodes as legacy.
        for (Rotation r : Rotation.values()) {
            var battery = new Battery(new BlockPos(-33, 71, 5), r);
            for (Optional<Battery> b : java.util.List.of(Optional.of(battery), Optional.<Battery>empty())) {
                var profile = new OutpostProfile(1, 0x1234_5678_9abcL, OutpostRegion.SNOW, 7, true, b);
                var back = OutpostProfile.CODEC.parse(JsonOps.INSTANCE,
                        OutpostProfile.CODEC.encodeStart(JsonOps.INSTANCE, profile).getOrThrow()).getOrThrow();
                check(back.equals(profile), "profile round trip " + r + " " + b.isPresent());
            }
            // battery frame: origin + local rotated about zero
            check(battery.at(5, 11, 14).equals(battery.origin().offset(new BlockPos(5, 11, 14).rotate(r))), "battery.at " + r);
        }
        var legacySite = new Site(new BlockPos(10, 64, 10), Rotation.NONE, Map.of(), true, 0, 0, 2, Map.of());
        var json = Site.CODEC.encodeStart(JsonOps.INSTANCE, legacySite).getOrThrow().getAsJsonObject();
        json.remove("profile");
        var legacy = Site.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        check(legacy.profile.version() == 0 && legacy.variant == 2, "legacy site without profile keeps version 0");

        // Placed family is saved on the site and never recomputed from the profile roll.
        for (int variant = 1; variant <= Outposts.CLIFF; variant++) {
            var profile = new OutpostProfile(1, 77L * variant, OutpostRegion.DESERT, 3, true, Optional.empty());
            var site = new Site(new BlockPos(0, 64, 0), Rotation.CLOCKWISE_90, Map.of(), false, 0, 0, variant, Map.of());
            var saved = Site.CODEC.parse(JsonOps.INSTANCE, Site.CODEC.encodeStart(JsonOps.INSTANCE, site).getOrThrow()).getOrThrow();
            check(saved.variant == variant && saved.rotation == Rotation.CLOCKWISE_90, "variant saved " + variant);
            check(profile.family() == profile.family(), "family stable");
        }

        // Variation inside a region across seeds, stability, terrain gates.
        var seen = new EnumMap<OutpostRegion, Set<Integer>>(OutpostRegion.class);
        int airfieldWet = 0, airfieldRough = 0, airfieldDry = 0;
        for (int i = 0; i < 20000; i++) {
            for (var region : OutpostRegion.values()) {
                for (boolean dry : new boolean[]{true, false}) {
                    int relief = i % 3 == 0 ? 2 : 12;
                    var p = new OutpostProfile(1, OutpostGeneration.mix(i * 31L + region.ordinal()), region, relief, dry, Optional.empty());
                    int f = p.family();
                    check(f == p.family() && f >= 1 && f <= Outposts.STOCKADE, "family range " + f);
                    seen.computeIfAbsent(region, k -> new HashSet<>()).add(f);
                    if (f == Outposts.AIRFIELD) {
                        if (!dry) airfieldWet++;
                        else if (relief > 5) airfieldRough++;
                        else airfieldDry++;
                    }
                }
            }
        }
        check(airfieldWet == 0 && airfieldRough == 0 && airfieldDry > 0, "airfield only on dry flat ground");
        for (var region : new OutpostRegion[]{OutpostRegion.SNOW, OutpostRegion.PLAINS, OutpostRegion.DESERT,
                OutpostRegion.SAVANNA, OutpostRegion.TAIGA, OutpostRegion.MEADOW})
            check(seen.get(region).size() >= 4, "within-region variety " + region + " " + seen.get(region));
        check(seen.get(OutpostRegion.SNOW).contains(Outposts.POLAR) && seen.get(OutpostRegion.DESERT).contains(Outposts.KASBAH)
                && seen.get(OutpostRegion.SAVANNA).contains(Outposts.STOCKADE), "regional themes");
        check(!seen.get(OutpostRegion.PLAINS).contains(Outposts.POLAR) && !seen.get(OutpostRegion.DESERT).contains(Outposts.POLAR),
                "snow family never in plains or desert");
        check(!seen.get(OutpostRegion.PLAINS).contains(Outposts.KASBAH) && !seen.get(OutpostRegion.SNOW).contains(Outposts.KASBAH),
                "kasbah never in plains or snow");
        LOG.info("REGIONAL pure passed families={}", seen);
    }

    private static Saved inspect(ServerLevel level, Real real, Saved prior) {
        check(Outposts.enabled(level), "pack not selected");
        var key = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getOrThrow(BuiltinStructures.PILLAGER_OUTPOST);
        check(level.getSeed() == Long.parseLong(real.seed()), "world seed " + level.getSeed());
        if (prior != null && prior.variant() > 0) {
            var saved = OutpostSites.get(level).all.get(prior.origin());
            check(saved != null && saved.rotation == prior.rotation() && saved.profile.equals(prior.profile())
                    && saved.variant == prior.variant(), "missing saved site before chunk load " + prior);
        }
        // A jigsaw point can be outside its owning start chunk.
        var point = real.query();
        if (real.region() == null) {
            var found = level.getChunkSource().getGenerator().findNearestMapStructure(level, HolderSet.direct(key), point, 100, false);
            check(found != null, "vanilla control missing");
            check(net.minecraft.world.level.ChunkPos.containing(found.getFirst()).equals(new net.minecraft.world.level.ChunkPos(real.chunkX(), real.chunkZ())), "vanilla locator changed");
        }
        long begin = System.nanoTime();
        var chunk = level.getChunk(real.chunkX(), real.chunkZ());
        LOG.info("REGIONAL full start chunk {} {} ms reopen={}", chunk.getPos(), (System.nanoTime() - begin) / 1_000_000, prior != null);
        var start = chunk.getStartForStructure(key.value());
        check(start != null && start.isValid(), "missing start " + chunk.getPos() + " seed " + real.seed());
        var main = (PoolElementStructurePiece) start.getPieces().getFirst();
        var id = ((SinglePoolElement) main.getElement()).getTemplateLocation();
        boolean marker = OutpostGeneration.isIntentionalVanilla(start);
        LOG.info("REGIONAL seed={} start={} id={} marker={} pieces={}", level.getSeed(), start.getChunkPos(), id, marker,
                start.getPieces().size());
        if (real.region() == null) {
            // Old-world control: vanilla tower, nothing registered, no military conversion.
            check(marker && id.toString().equals("minecraft:pillager_outpost/base_plate"), "vanilla control not vanilla");
            check(OutpostSites.get(level).all.isEmpty(), "vanilla outpost registered as site");
            var t = new OutpostTerrain(level.getChunkSource().getGenerator(), level, level.getChunkSource().randomState());
            var inland = t.battery(main.getBoundingBox().getCenter(), 24);
            LOG.info("REGIONAL inland control battery={}", inland);
            check(inland.isEmpty(), "inland control produced a battery " + inland);
            return new Saved(main.getPosition(), main.getRotation(), 0, OutpostProfile.LEGACY, "");
        }
        check(!marker, "real regional location is on the vanilla branch; choose another");
        check(start.getChunkPos().equals(chunk.getPos()), "wrong start chunk");
        boolean cliff = real.seed().equals("2185847");
        var center = cliff ? real.query() : main.getBoundingBox().getCenter();
        var terrain = new OutpostTerrain(level.getChunkSource().getGenerator(), level, level.getChunkSource().randomState());
        var profile = terrain.survey(center, OutpostGeneration.site(level.getSeed(),
                start.getChunkPos().x(), start.getChunkPos().z()), Optional.empty());
        check(profile.region() == real.region(), "region " + profile.region() + " expected " + real.region());
        var coast = terrain.battery(center, main.getBoundingBox().getXSpan() / 2);
        LOG.info("REGIONAL profile region={} relief={} dry={} family={} coast={}", profile.region(), profile.relief(),
                profile.dry(), Outposts.variantName(profile.family()), coast);
        if (real.seed().equals("481924")) {
            // Plains inland negative from the terrain search: eligible terrain must not produce a battery.
            var plains = new BlockPos(3816, 67, -9960);
            var p = terrain.survey(plains, 1L, Optional.empty());
            var none = terrain.battery(plains, 24);
            LOG.info("REGIONAL inland plains {} region={} battery={}", plains, p.region(), none);
            check(p.region() == OutpostRegion.PLAINS && none.isEmpty(), "inland plains control " + p.region() + " " + none);
        }
        if (real.battery() == null) {
            check(coast.isEmpty(), "inland/no-coast control produced a battery " + coast);
        } else {
            check(coast.isPresent() && coast.get().origin().equals(real.battery()) && coast.get().rotation() == real.rotation(),
                    "coastal battery replay " + coast);
        }
        // Placed site: saved variant equals the placed template and survives a save and reload unchanged.
        int variant = 0;
        for (int v = 1; v <= Outposts.CLIFF; v++)
            if (id.equals(Outposts.regional(v))) variant = v;
        check(variant > 0, "placed template is not a yard: " + id);
        var origin = variant == Outposts.AIRFIELD
                ? main.getPosition().offset(new BlockPos(16, 0, 32).rotate(main.getRotation())) : main.getPosition();
        var site = OutpostSites.get(level).all.get(origin);
        check(site != null && site.variant == variant && site.rotation == main.getRotation(), "site not registered as placed");
        check(site.profile.version() == 1 && site.profile.region() == real.region(), "saved profile " + site.profile);
        check(variant == (cliff ? Outposts.CLIFF : profile.family()), "wrong placed family " + id);
        check(site.profile.battery().equals(coast), "wrong saved battery");
        check(site.profile.seed() == profile.seed() && site.profile.relief() == profile.relief()
                && site.profile.dry() == profile.dry(), "saved survey " + site.profile);
        check(start.getPieces().size() == (cliff || coast.isPresent() ? 2 : 1), "wrong piece count");
        if (coast.isPresent()) {
            var piece = (PoolElementStructurePiece) start.getPieces().get(1);
            check(((SinglePoolElement) piece.getElement()).getTemplateLocation().equals(Reference.id("outpost/regional/coast_battery"))
                    && piece.getRotation() == coast.get().rotation() && piece.getPosition().equals(coast.get().origin()),
                    "battery ID or transform");
            check(!piece.getBoundingBox().intersects(main.getBoundingBox()), "battery overlaps main piece");
            var pad = coast.get().at(5, 11, 14);
            check(level.getBlockState(pad.below()).isSolid() && level.isEmptyBlock(pad), "battery pad " + pad);
        }
        for (var piece : start.getPieces()) {
            var box = piece.getBoundingBox();
            for (int x = box.minX() >> 4; x <= box.maxX() >> 4; x++)
                for (int z = box.minZ() >> 4; z <= box.maxZ() >> 4; z++) level.getChunk(x, z);
        }
        check(OutpostRepair.strength(level, site) == 25 && OutpostRepair.operational(level, site), "command floor " + origin);
        if (cliff) {
            check(origin.equals(new BlockPos(-1100, 67, 10384)) && site.rotation == Rotation.CLOCKWISE_180, "cliff transform");
            var tag = start.getPieces().get(1).createTag(StructurePieceSerializationContext.fromLevel(level));
            var depths = tag.getByteArray("Depths").orElseThrow();
            supports(level, site, main, depths);
            OutpostCliffClientGameTest.geometry(level, site, site.rotation);
            approaches(level, site);
        } else if (real.region() == OutpostRegion.PLAINS || real.region() == OutpostRegion.SAVANNA) {
            boolean west = real.region() == OutpostRegion.PLAINS;
            check(variant == Outposts.AIRFIELD && main.getPosition().equals(west ? new BlockPos(-5793, 62, 16766)
                    : new BlockPos(-1809, 67, -256)) && main.getRotation() == (west ? Rotation.CLOCKWISE_180 : Rotation.CLOCKWISE_90),
                    "airfield transform " + main.getPosition());
        } else if (real.region() == OutpostRegion.JUNGLE) {
            check(variant == 1 && center.equals(real.query()) && site.rotation == Rotation.CLOCKWISE_90
                    && origin.equals(new BlockPos(-6416, 92, 31935)), "jungle field transform");
            for (int x : new int[]{7, 40}) {
                var pad = site.at(x, 9, 41);
                check(level.getBlockState(pad.below()).isSolid() && level.isEmptyBlock(pad), "jungle roof " + pad);
            }
        }
        var home = OutpostGuards.posts(site).getFirst();
        return new Saved(origin, site.rotation, variant, site.profile, OutpostLoadouts.weapon(site, home, 0, false));
    }

    private static void approaches(ServerLevel level, Site site) {
        for (int[] shaft : new int[][]{{6, 18, 12, 26}, {19, 31, 12, 26}, {65, 87, 4, 30}}) {
            for (int x = shaft[0]; x <= shaft[1]; x++) for (int z = shaft[2]; z <= shaft[3]; z++) {
                var pos = site.at(x, 1, z);
                int top = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE,
                        pos.getX(), pos.getZ());
                check(top == pos.getY(), "blocked shaft " + pos + " top " + level.getBlockState(pos.atY(top - 1)));
            }
            LOG.info("REGIONAL clear shaft x={}..{} z={}..{}", shaft[0], shaft[1], shaft[2], shaft[3]);
        }
        for (int x = -16; x <= 111; x++) for (int z = 50; z <= 62; z++) {
            if (x >= 0 && x < 96) continue;
            for (int y = 1; y <= 10; y++) {
                var p = site.at(x, y, z);
                var state = level.getBlockState(p);
                check(state.getCollisionShape(level, p).isEmpty() && state.getFluidState().isEmpty(), "approach " + p + state);
            }
        }
        check(level.getBlockState(site.at(21, 37, 11)).is(Blocks.SPRUCE_LEAVES), "outside tree missing");
        check(level.getBlockState(site.at(40, 1, 57)).is(Blocks.SNOW), "outside snow missing");
        int pools = 0;
        for (int[] at : new int[][]{{17, 4}, {17, 6}, {35, 4}, {23, 4}, {23, 8}}) {
            var state = level.getBlockState(site.at(at[0], 0, at[1]));
            if (!state.getFluidState().isEmpty()) pools++;
        }
        check(pools > 0, "outside pools missing");
        LOG.info("REGIONAL outside pools={} tree, snow and runway approaches intact", pools);
    }

    private static void supports(ServerLevel level, Site site, PoolElementStructurePiece main, byte[] depths) {
        int[] counts = new int[OutpostTerrain.MAX_FILL + 1];
        var box = main.getBoundingBox();
        int gaps = 0;
        var rejected = new java.util.TreeMap<Integer, Integer>();
        var rows = new java.util.TreeMap<Integer, Integer>();
        int[] actual = new int[counts.length];
        for (int z = 3; z < 72; z++) for (int x = 0; x < 96; x++) {
            if (!OutpostGeneration.bearing(x, z)) continue;
            var p = site.at(x, 0, z);
            int depth = depths[(p.getZ() - box.minZ()) * box.getXSpan() + p.getX() - box.minX()];
            counts[depth]++;
            if (x == 46 && (z == 5 || z == 6) || x == 47 && z == 9) check(depth == 6, "deep support " + p);
            int fill = 0;
            while (fill <= OutpostTerrain.MAX_FILL && level.getBlockState(p.below(fill + 1)).is(Blocks.POLISHED_ANDESITE)) fill++;
            check(fill <= OutpostTerrain.MAX_FILL, "overdeep support " + p);

            var contact = level.getBlockState(p.below(fill + 1));
            if (!level.getBlockState(p).isSolid() || !level.getFluidState(p).isEmpty() || !contact.isSolid() || !contact.getFluidState().isEmpty()) {
                int gap = 0;
                while (gap < 32 && level.getBlockState(p.below(gap + 1)).isAir()) gap++;
                rejected.merge(gap, 1, Integer::sum);
                rows.merge(z, 1, Integer::sum);
                if (gaps++ < 8) LOG.error("REGIONAL support {},{} depth={} actual={} contact={}", x, z, depth, fill, contact);
            } else actual[fill]++;
            if (depth == 6) {
                for (int h = 1; h <= 7; h++) {
                    var rock = level.getBlockState(p.below(h));
                    check(rock.isSolid() && rock.getFluidState().isEmpty(), "broken canyon footing " + p.below(h));
                }
                check(level.isEmptyBlock(p.below(8)), "carving below footing suppressed " + p);
                LOG.info("REGIONAL deepest {} fill={} bearing={} y60={}", p, fill, contact, level.getBlockState(p.below(7)));
            }
        }
        if (gaps > 0) LOG.error("REGIONAL rejected depths={} rows={}", rejected, rows);
        for (int h = 1; h <= 16; h++) check(level.isEmptyBlock(site.at(46, -h, 3)), "outside canyon changed " + h);
        check(level.getBlockState(site.at(46, -17, 3)).is(Blocks.GRAVEL)
                && level.getBlockState(site.at(46, -18, 3)).is(Blocks.GRAVEL), "outside canyon floor changed");
        var chunk = level.getChunkAt(site.at(46, 0, 5));
        var original = new CarvingMask(chunk.getHeight(), chunk.getMinY());
        original.setAdditionalMask((x, y, z) -> y == 40);
        var mask = OutpostGeneration.guardFootings(original, level.structureManager(), chunk);
        check(mask != original && mask.get(6, 40, 11) && mask.get(6, 60, 11) && !original.get(6, 60, 11)
                && !mask.get(6, 59, 11) && !mask.get(6, 60, 13), "mask limits or composition");
        mask.set(6, 41, 11);
        check(original.get(6, 41, 11) && mask.stream(chunk.getPos()).count() == 1
                && java.util.Arrays.equals(original.toArray(), mask.toArray()), "mask history");
        LOG.info("REGIONAL foundation planned={} actual={} gaps={}", java.util.Arrays.toString(counts),
                java.util.Arrays.toString(actual), gaps);
        check(java.util.Arrays.equals(counts, new int[]{5768, 45, 39, 35, 22, 11, 3}) && gaps == 0, "foundation audit");
    }

    private static void check(boolean ok, String message) {
        if (!ok) {
            LOG.error("REGIONAL failed {}", message);
            throw new AssertionError(message);
        }
    }
}
