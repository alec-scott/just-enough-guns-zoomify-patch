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
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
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
import ttv.migami.jeg.outpost.OutpostProfile.Battery;
import ttv.migami.jeg.outpost.OutpostSites.Site;

public final class OutpostRegionalClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private record Real(String seed, int chunkX, int chunkZ, BlockPos query, OutpostRegion region, BlockPos battery, Rotation rotation) {}

    private static final Real[] REAL = {
            new Real("481924", 274, -537, new BlockPos(4391, 72, -8584), OutpostRegion.TAIGA,
                    new BlockPos(4375, 67, -8554), Rotation.NONE),
            new Real("875137", 131, -372, new BlockPos(2104, 104, -5944), OutpostRegion.MEADOW, null, null),
            new Real("2185847", -73, 646, new BlockPos(-1160, 72, 10328), OutpostRegion.SNOW, null, null),
            new Real("875137", -365, 1045, new BlockPos(-5832, 63, 16727), OutpostRegion.PLAINS, null, null),
            new Real("1268350", -116, -14, new BlockPos(-1848, 68, -216), OutpostRegion.SAVANNA, null, null),
            new Real("3365486", -402, 1997, new BlockPos(-6439, 104, 31959), OutpostRegion.JUNGLE, null, null),
            // Inland negative control with vanilla marker: first outpost near spawn on the generation test's seed.
            new Real("481924", -51, 2, BlockPos.ZERO, null, null, null)
    };

    @Override
    public void runTest(ClientGameTestContext context) {
        mixedDecks(context);
        if (System.getenv("JEG_MIXED_AA") != null) return;
        if (System.getenv("JEG_ICE") != null) {
            ice(context);
        }
        pure();
        for (var rotation : Rotation.values()) {
            var origin = new BlockPos(0, 67, 0);
            var area = new OutpostGeneration.PortArea(origin, rotation);
            for (var mount : CoastalBatteryLayout.CASEMATES.mounts()) {
                int x = mount.position().getX();
                for (int z : new int[]{15, 16, 19, 29, 31, 32}) {
                    var pos = origin.offset(new BlockPos(x, 5, z).rotate(rotation));
                    check(area.contains(pos) == (z >= 16 && z <= 31), "port depth " + pos);
                    check(!area.contains(pos.above(2)) && !area.contains(pos.below(4)), "port height " + pos);
                    var outside = pos.offset(new BlockPos(4, 0, 0).rotate(rotation));
                    check(!area.contains(outside) && !area.intersects(outside.below(6), 12), "outside port " + pos);
                    check(!area.intersects(pos.below(6), 3), "short trunk " + pos);
                    check(area.intersects(pos.below(6), 12) == area.contains(pos), "trunk " + pos);
                }
            }
        }
        // Force the outer canopy chunk through FEATURES before the battery face chunk.
        try (var outer = context.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(ui -> ui.setSeed(REAL[0].seed())).create()) {
            outer.getServer().runOnServer(s -> {
                var level = s.overworld();
                level.getChunk(273, -532);
                level.getChunk(273, -534);
                sights(level, new Battery(REAL[0].battery(), Rotation.NONE), "shore-first");
            });
        }
        for (Real real : REAL) {
            boolean obstructed = real.region() == OutpostRegion.TAIGA;
            TestWorldSave save;
            Saved before;
            try (var world = context.worldBuilder().setUseConsistentSettings(false)
                    .adjustSettings(ui -> ui.setSeed(real.seed())).create()) {
                save = world.getWorldSave();
                if (real == REAL[0]) world.getServer().runOnServer(s -> {
                    palettes(s.overworld());
                    s.overworld().getChunk(273, -535);
                });
                before = world.getServer().computeOnServer(s -> inspect(s.overworld(), real, null));
                if (obstructed) {
                    var server = world.getServer();
                    var post = before.profile().batteryGuardHome().orElseThrow();
                    server.runOnServer(s -> s.overworld().setBlockAndUpdate(post, Blocks.GOLD_BLOCK.defaultBlockState()));
                    approach(context, server, before, true);
                }
            }
            try (var world = save.open()) {
                var after = world.getServer().computeOnServer(s -> inspect(s.overworld(), real, before));
                check(before.equals(after), "changed across reopen " + before + " -> " + after);
                LOG.info("REGIONAL RELOADED {}", after);
                if (obstructed) {
                    var server = world.getServer();
                    var post = after.profile().batteryGuardHome().orElseThrow();
                    server.runOnServer(s -> {
                        var level = s.overworld();
                        var site = OutpostSites.get(level).all.get(after.origin());
                        OutpostReinforcements.checkRoster(level, site);
                        check(site.staffed && !site.vacancies.contains(post) && !site.homes.containsValue(post)
                                && level.getBlockState(post).is(Blocks.GOLD_BLOCK), "blocked post after reload");
                        level.removeBlock(post, false);
                    });
                }
                if (after.variant() == Outposts.CLIFF || after.profile().battery().isPresent())
                    approach(context, world.getServer(), after, false);
                if (obstructed) world.getServer().runOnServer(s -> {
                    var level = s.overworld();
                    var site = OutpostSites.get(level).all.get(after.origin());
                    var post = after.profile().batteryGuardHome().orElseThrow();
                    var id = site.homes.entrySet().stream().filter(e -> post.equals(e.getValue())).findFirst().orElseThrow().getKey();
                    ((Pillager) level.getEntity(id)).kill(level);
                    check(site.vacancies.contains(post), "sentry death not recorded");
                });
                if (after.variant() == Outposts.CLIFF)
                    OutpostCliffClientGameTest.dispatch(context, world.getServer(), after.origin());
            }
            if (obstructed) try (var world = save.open()) {
                context.waitTicks(40);
                world.getServer().runOnServer(s -> {
                    var site = OutpostSites.get(s.overworld()).all.get(before.origin());
                    var post = before.profile().batteryGuardHome().orElseThrow();
                    check(site.vacancies.contains(post) && !site.homes.containsValue(post), "sentry vacancy lost");
                    LOG.info("REGIONAL blocked post retried and death persisted {}", post);
                });
            }
            if (System.getenv("JEG_PORTS_ONLY") != null) return;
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

    private static void ice(ClientGameTestContext context) {
        for (String seed : new String[]{"481924", "875137"}) {
            int[][] owners = seed.equals("481924") ? new int[][]{{137, -341}, {-78, -29}, {274, -537}}
                    : new int[][]{{369, -367}, {-141, -155}, {178, 239}};
            TestWorldSave save;
            var profiles = new java.util.ArrayList<OutpostProfile>();
            try (var world = context.worldBuilder().setUseConsistentSettings(false)
                    .adjustSettings(ui -> ui.setSeed(seed)).create()) {
                save = world.getWorldSave();
                for (var owner : owners)
                    profiles.add(world.getServer().computeOnServer(s -> iceSite(s.overworld(), owner[0], owner[1], false)));
            }
            try (var world = save.open()) {
                for (int i = 0; i < owners.length; i++) {
                    var owner = owners[i];
                    var after = world.getServer().computeOnServer(s -> iceSite(s.overworld(), owner[0], owner[1], true));
                    check(after.equals(profiles.get(i)), "coast changed on reopen " + after);
                }
            }
        }
    }

    private static OutpostProfile iceSite(ServerLevel level, int cx, int cz, boolean reload) {
        var structure = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getOrThrow(BuiltinStructures.PILLAGER_OUTPOST);
        var start = level.getChunk(cx, cz).getStartForStructure(structure.value());
        check(start != null && start.isValid(), "missing coast " + cx);
        var yard = (PoolElementStructurePiece) start.getPieces().getFirst();
        var box = yard.getBoundingBox();
        var id = ((SinglePoolElement) yard.getElement()).getTemplateLocation();
        var site = OutpostSites.get(level).all.get(yard.getPosition());
        check(site != null && site.rotation == yard.getRotation() && id.equals(Outposts.regional(site.variant)), "yard " + id);
        LOG.info("ICE saved {} {} {} {}", cx, reload, site.profile, start.getPieces().size());
        var expected = switch (cx) {
            case 137 -> new Battery(new BlockPos(2263, 70, -5444), Rotation.CLOCKWISE_180);
            case 274 -> new Battery(new BlockPos(4375, 67, -8554), Rotation.NONE);
            case -141 -> new Battery(new BlockPos(-2240, 63, -2418), Rotation.NONE);
            case 178 -> new Battery(new BlockPos(2825, 68, 3800), Rotation.CLOCKWISE_90);
            default -> null;
        };
        check(site.profile.battery().map(Battery::origin).equals(Optional.ofNullable(expected).map(Battery::origin))
                && site.profile.battery().map(Battery::rotation).equals(Optional.ofNullable(expected).map(Battery::rotation)),
                "unexpected placement " + cx + " " + site.profile);
        check(start.getPieces().size() == (expected == null ? 1 : 3), "piece count " + cx);
        if (reload) return site.profile;
        var source = level.getChunkSource();
        var survey = new CoastalTerrain.Sampled(source.getGenerator(), level, source.randomState());
        var result = CoastalTerrain.fit(survey, box.getCenter(), box, box.getXSpan() / 2,
                CoastalTerrain.yardExits(yard.getPosition(), yard.getRotation(), false),
                CoastalBatteryLayout.CASEMATES.size(), CoastalTerrain.Rule.GRADED);
        LOG.info("ICE {} [{},{}] {} {} {} pieces={} fit={} candidates={} columns={} reasons={}", level.getSeed(),
                cx, cz, id, yard.getPosition(), yard.getRotation(), start.getPieces().size(),
                result.fit().map(f -> f.origin() + " " + f.rotation() + " " + f.reach() + " walk=" + f.routeSteps()),
                result.candidates(), result.samples(), result.rejected());
        Battery original = switch (cx) {
            case 137 -> expected;
            case -78 -> new Battery(new BlockPos(-1215, 63, -514), Rotation.CLOCKWISE_180);
            case 369 -> new Battery(new BlockPos(5950, 64, -5851), Rotation.COUNTERCLOCKWISE_90);
            default -> null;
        };
        if (original != null) for (int mx : CoastalTerrain.MOUNTS) {
            var ice = new StringBuilder();
            for (int t = 8; t <= 100; t++) {
                var pos = original.at(mx, 0, t + 10);
                int top = survey.sightHeight(pos.getX(), pos.getZ());
                int actual = 1 + level.getChunkAt(pos).getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE,
                        pos.getX(), pos.getZ());
                if (top > 63 || actual > 63) ice.append(" ").append(t).append("=").append(top).append("/").append(actual);
            }
            LOG.info("PILLARS {} {} {}", cx, mx, ice);
        }
        var coast = result.fit().map(f -> new Battery(f.origin(), f.rotation(), CoastalBatteryLayout.CASEMATES.template()));
        check(site.profile.battery().equals(coast), "coast mismatch " + cx);
        check(start.getPieces().size() == result.fit().map(f -> f.support().isEmpty() ? 2 : 3).orElse(1), "pieces " + cx);
        return site.profile;
    }

    private static BlockPos firstBlock(ServerLevel level, Vec3 from, Vec3 to) {
        var hit = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, CollisionContext.empty()));
        return hit.getType() == HitResult.Type.MISS ? null : hit.getBlockPos();
    }

    private static void sights(ServerLevel level, Battery battery, String phase) {
        for (int cx = 272; cx <= 276; cx++)
            for (int cz = -534; cz <= -527; cz++) level.getChunk(cx, cz);
        int failures = 0;
        int offLaneLogs = 0, offLaneLeaves = 0;
        var area = new OutpostGeneration.PortArea(battery.origin(), battery.rotation());
        for (int x = 0; x < 33; x++) for (int z = 16; z <= 31; z++) for (int y = 2; y <= 6; y++) {
            var pos = battery.at(x, y, z);
            if (area.contains(pos)) continue;
            var state = level.getBlockState(pos);
            if (state.is(Blocks.SPRUCE_LOG)) offLaneLogs++;
            if (state.is(Blocks.SPRUCE_LEAVES)) offLaneLeaves++;
        }
        LOG.info("PORT {} off-lane spruce logs={} leaves={} former trunk blocks={} {}", phase, offLaneLogs, offLaneLeaves,
                level.getBlockState(battery.at(5, 5, 27)), level.getBlockState(battery.at(3, 4, 29)));
        for (var mount : CoastalBatteryLayout.CASEMATES.mounts()) {
            var base = Vec3.atBottomCenterOf(battery.at(mount.position()));
            var rest = base.add(0, CoastalTerrain.MUZZLE_UP, CoastalTerrain.MUZZLE_OUT);
            double barrel = CoastalTerrain.MUZZLE_OUT - 0.5175;
            for (int angle = -8; angle <= 8; angle++) {
                var dir = Vec3.directionFromRotation(0, angle);
                var target = base.add(dir.scale(106)).add(0, 62.8 - base.y, 0);
                double pitch = Math.toRadians(CoastalTerrain.elevation(106 - CoastalTerrain.MUZZLE_OUT, target.y - rest.y));
                var laid = base.add(dir.scale(0.5175 + barrel * Math.cos(pitch)))
                        .add(0, CoastalTerrain.MUZZLE_UP + barrel * Math.sin(pitch), 0);
                for (var from : new Vec3[]{rest, laid}) {
                    var hit = firstBlock(level, from, target);
                    if (hit == null) continue;
                    LOG.error("PORT {} {} angle={} {} first={} {}", phase, mount.key(), angle,
                            from == rest ? "rest" : "laid", hit, level.getBlockState(hit));
                    failures++;
                }
            }
        }
        var replay = firstBlock(level, new Vec3(4380.5, 73.1601, -8536.5554), new Vec3(4391.5, 62.8, -8438.1));
        check(replay == null, "west replay " + replay);
        check(failures == 0, "obstructed Taiga sights " + failures);
        LOG.info("PORT {} 102 Taiga rays clear at 106 blocks plus west replay", phase);
    }

    private static void approach(ClientGameTestContext context, TestServerContext server, Saved saved, boolean blocked) {
        server.runCommand("gamemode creative @a");
        server.runCommand("difficulty normal");
        server.runCommand("gamerule spawn_mobs true");
        var center = server.computeOnServer(s -> OutpostSites.get(s.overworld()).all.get(saved.origin()).center);
        server.runCommand("forceload add " + (center.getX() - 80) + " " + (center.getZ() - 80)
                + " " + (center.getX() + 80) + " " + (center.getZ() + 80));
        var keys = saved.variant() == Outposts.CLIFF ? java.util.List.of("mk42_w", "mk42_e")
                : saved.profile().batteryLayout().orElseThrow().mounts().stream().map(CoastalBatteryLayout.Mount::key).toList();
        server.runOnServer(s -> {
            var level = s.overworld();
            var site = OutpostSites.get(level).all.get(saved.origin());
            if (blocked || saved.profile().region() != OutpostRegion.TAIGA) check(!site.staffed, "staffed before approach");
            var mount = OutpostDefences.mounts(site).stream().filter(m -> m.key().equals(keys.getFirst())).findFirst().orElseThrow();
            var pos = mount.pos(site).offset(new BlockPos(0, 0, 145).rotate(mount.rotation(site)));
            check(!center.closerThan(pos, 137), "inside normal staff radius");
            level.players().getFirst().teleportTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        });
        if (blocked) {
            for (int tick = 0; tick < 640; tick += 20) {
                context.waitTicks(20);
                if (server.computeOnServer(s -> {
                    var site = OutpostSites.get(s.overworld()).all.get(saved.origin());
                    var post = site.profile.batteryGuardHome().orElseThrow();
                    check(!site.homes.containsValue(post) && !site.vacancies.contains(post), "blocked sentry classified as casualty");
                    return site.staffed && site.rosterChecked;
                })) return;
            }
            throw new AssertionError("blocked post prevented yard staffing");
        }
        awaitCrew(context, server, saved, keys, "first approach");
        if (saved.profile().battery().isPresent()) {
            var gallery = saved.profile().battery().orElseThrow().at(13, 4, 5);
            server.runOnServer(s -> s.overworld().players().getFirst().teleportTo(
                    gallery.getX() + 0.5, gallery.getY(), gallery.getZ() + 0.5));
            awaitCrew(context, server, saved, keys, "gallery");
        }
    }

    private static void awaitCrew(ClientGameTestContext context, TestServerContext server, Saved saved,
                                  java.util.List<String> keys, String phase) {
        for (int tick = 0; tick < 640; tick += 20) {
            context.waitTicks(20);
            boolean report = tick == 620;
            if (server.computeOnServer(s -> {
                var level = s.overworld();
                var site = OutpostSites.get(level).all.get(saved.origin());
                var crew = new HashSet<java.util.UUID>();
                for (var key : keys) {
                    var id = site.assets.get(key);
                    if (id != null && level.getEntity(id) instanceof Mk42Entity gun
                            && gun.getControllingPassenger() instanceof Pillager p && p.isAlive()
                            && p.entityTags().contains("jeg_outpost_gun:" + id)) crew.add(p.getUUID());
                }
                var post = site.profile.batteryGuardHome();
                if (report) post.ifPresent(pos -> LOG.info("REGIONAL {} mounted={} post={} ticking={} free={} floor={} feet={} head={}",
                        phase, crew, pos, level.isPositionEntityTicking(pos), OutpostGuards.freePost(level, pos),
                        level.getBlockState(pos.below()), level.getBlockState(pos), level.getBlockState(pos.above())));
                if (crew.size() != keys.size() || !site.staffed || !site.homes.values().containsAll(OutpostGuards.posts(site))) return false;
                if (post.isPresent() && site.homes.entrySet().stream().noneMatch(entry -> entry.getValue().equals(post.get())
                        && !crew.contains(entry.getKey()) && level.getEntity(entry.getKey()) instanceof Pillager p && p.isAlive())) return false;
                LOG.info("REGIONAL {} {} mounted={} roster={} assets={} player={}", phase, keys, crew, site.homes.size(),
                        site.assets.keySet(), level.players().getFirst().blockPosition());
                return true;
            })) return;
        }
        server.runOnServer(s -> {
            var site = OutpostSites.get(s.overworld()).all.get(saved.origin());
            throw new AssertionError(phase + " " + keys + " homes=" + site.homes + " vacancies=" + site.vacancies + " assets=" + site.assets.keySet()
                    + " player=" + s.overworld().players().getFirst().blockPosition());
        });
    }

    private record Saved(BlockPos origin, Rotation rotation, int variant, OutpostProfile profile, String weapon) {}

    private static CoastalTerrain.Result iceFit(Rotation rotation, int obstruction) {
        var forward = new BlockPos(0, 0, 1).rotate(rotation);
        var survey = new CoastalTerrain.Survey() {
            final Set<Long> sampled = new HashSet<>();
            public int sea() { return 63; }
            public int maxY() { return 319; }
            public int samples() { return sampled.size(); }
            public int height(int x, int z) {
                sampled.add(CoastalTerrain.key(x, z));
                return 63;
            }
            public boolean ocean(int x, int z) {
                sampled.add(CoastalTerrain.key(x, z));
                return x * forward.getX() + z * forward.getZ() >= 64;
            }
            public int floor(int x, int z) { return ocean(x, z) ? 55 : 63; }
            public int sightHeight(int x, int z) {
                int side = x * forward.getZ() - z * forward.getX();
                return ocean(x, z) && (obstruction == 2 || obstruction == 1 && side == 0) ? 85 : floor(x, z);
            }
        };
        var box = new net.minecraft.world.level.levelgen.structure.BoundingBox(-23, 63, -23, 23, 80, 23);
        return CoastalTerrain.fit(survey, box.getCenter(), box, 24, java.util.List.of(),
                CoastalBatteryLayout.CASEMATES.size(), CoastalTerrain.Rule.GRADED);
    }

    /** Selector, codec and persistence rules that need no world. */
    private static void pure() {
        for (var rotation : Rotation.values()) {
            var clear = iceFit(rotation, 0);
            var alternate = iceFit(rotation, 1);
            var blocked = iceFit(rotation, 2);
            LOG.info("ICE synthetic {} clear={} alternate={} blocked={} samples={}/{}/{}", rotation,
                    clear.fit().map(CoastalTerrain.Fit::origin), alternate.fit().map(CoastalTerrain.Fit::origin),
                    blocked.rejected(), clear.samples(), alternate.samples(), blocked.samples());
            check(clear.fit().orElseThrow().rotation() == rotation && alternate.fit().orElseThrow().rotation() == rotation
                    && !clear.fit().get().origin().equals(alternate.fit().get().origin()), "alternate shore " + rotation);
            check(blocked.fit().isEmpty() && blocked.rejected().containsKey("probe-budget"), "blocked shore " + rotation);
        }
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

    private static void mixedDecks(ClientGameTestContext context) {
        TestWorldSave save;
        try (var world = context.worldBuilder().create()) {
            save = world.getWorldSave();
            world.getServer().runOnServer(s -> mixedDecks(s.overworld(), false));
        }
        try (var world = save.open()) {
            world.getServer().runOnServer(s -> mixedDecks(s.overworld(), true));
        }
    }

    private static void airfieldFlags(ServerLevel level) {
        var plan = new OutpostRepairPlan(level, Outposts.AIRFIELD, 3, null);
        for (var rotation : Rotation.values()) {
            var place = new BlockPos(128, 128, 128);
            var origin = place.offset(new BlockPos(16, 0, 32).rotate(rotation));
            var raw = new Site(origin, rotation, Map.of(), false, 0, 0, Outposts.AIRFIELD, Map.of());
            var json = Site.CODEC.encodeStart(JsonOps.INSTANCE, raw).getOrThrow().getAsJsonObject();
            // Seeds 0, 1 and 2 roll west, neither and east respectively.
            for (int seed = 0; seed < 3; seed++) {
                var profile = new OutpostProfile(3, seed, OutpostRegion.PLAINS, 3, true, Optional.empty());
                json.add("profile", OutpostProfile.CODEC.encodeStart(JsonOps.INSTANCE, profile).getOrThrow());
                var site = Site.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
                var roof = plan.blueprint(site);
                for (int center : new int[]{14, 33})
                    for (int x = center - 2; x <= center + 2; x++)
                        for (int z = 37; z <= 40; z++) {
                            var pos = site.at(x, 8, z);
                            level.setBlock(pos, roof.get(pos), 18);
                            for (int h = 1; h <= 8; h++) level.setBlock(pos.above(h), Blocks.AIR.defaultBlockState(), 18);
                        }
                int x = seed == 2 ? 33 : 14;
                var cells = RegionalScenery.plan(level, site);
                check(cells.stream().filter(c -> c.state().is(Blocks.YELLOW_WOOL)).count() == 9, "one flag");
                for (var cell : cells) {
                    if (cell.y() >= 9 && cell.z() == 38 && Math.abs(cell.x() - x) <= 2)
                        level.setBlock(site.at(cell.x(), cell.y(), cell.z()), cell.state(), 18);
                }
                var mast = place.offset(new BlockPos(x + 14, 9, 70).rotate(rotation));
                check(level.getBlockState(mast).is(Blocks.YELLOW_CONCRETE), "mast base");
                for (int y = 1; y <= 6; y++)
                    check(level.getBlockState(mast.above(y)).is(Blocks.DARK_OAK_FENCE), "flagpole");
                check(level.getBlockState(mast.above(7)).is(Blocks.LANTERN), "mast light");
                for (int y = 13; y <= 15; y++) {
                    check(level.getBlockState(site.at(x, y, 38)).is(y == 14 ? Blocks.YELLOW_WOOL : Blocks.WHITE_WOOL), "chevron");
                    check(level.getBlockState(site.at(x + 1, y, 38)).is(y == 14 ? Blocks.WHITE_WOOL : Blocks.YELLOW_WOOL), "point");
                    check(level.getBlockState(site.at(x + 2, y - 1, 38)).is(Blocks.YELLOW_WOOL), "fold");
                }
                check(RegionalScenery.plan(level, site).stream().noneMatch(c -> c.state().is(Blocks.YELLOW_WOOL)),
                        "occupied roof");
            }
        }
    }

    private static void mixedDecks(ServerLevel level, boolean reopened) {
        if (!reopened) airfieldFlags(level);
        var distant = new Site(new BlockPos(80000, 100, 80000), Rotation.NONE, Map.of(), false, 0, 0, 2, Map.of(), true);
        OutpostScenery.install(level, distant);
        check(distant.decorPending && !level.hasChunkAt(distant.at(40, 9, 41)), "unloaded deck");
        for (int x = -2; x <= 1; x++)
            for (int z = -2; z <= 1; z++) level.getChunk(x, z);
        int index = 0;
        for (int variant : new int[]{2, 3, Outposts.KASBAH}) {
            var plan = new OutpostRepairPlan(level, variant, 3, null);
            check(plan.hasCore(), "missing mixed deck template");
            for (var rotation : Rotation.values()) {
                for (int mode = 0; mode < 4; mode++) {
                    var region = mode == 0 ? OutpostRegion.SNOW : mode == 1 ? OutpostRegion.MOUNTAIN : OutpostRegion.PLAINS;
                    boolean flak = mode != 3;
                    var origin = new BlockPos(0, 70 + 5 * index++, 0).subtract(new BlockPos(24, 0, 24).rotate(rotation));
                    var raw = new Site(origin, rotation, Map.of(), false, 0, 0, variant, Map.of(), !reopened);
                    var json = Site.CODEC.encodeStart(JsonOps.INSTANCE, raw).getOrThrow().getAsJsonObject();
                    Site site;
                    int seed = 0;
                    do {
                        var profile = new OutpostProfile(3, seed++, region, 3, true, Optional.empty());
                        json.add("profile", OutpostProfile.CODEC.encodeStart(JsonOps.INSTANCE, profile).getOrThrow());
                        site = Site.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
                        check(seed < 64 && (mode >= 2 || seed == 1), "missing roof role " + region);
                    } while (OutpostDefences.mounts(site).stream().anyMatch(m -> m.key().equals("flak_roof_east")) != flak);
                    var roof = plan.blueprint(site);
                    if (!reopened) {
                        for (var entry : roof.entrySet()) {
                            int y = entry.getKey().getY() - origin.getY();
                            if (y == 8 || y == 9) level.setBlock(entry.getKey(), entry.getValue(), 18);
                        }
                    }
                    OutpostScenery.install(level, site);
                    check(!site.decorPending, "decor deferred");
                    String label = variant + " " + rotation + " " + region + " flak=" + flak;
                    for (int[] point : new int[][]{{36,41},{36,42},{36,43},{37,44},{38,45},{39,45},{40,45},
                            {41,45},{42,45},{43,44},{44,43},{44,42},{44,41}}) {
                        var p = site.at(point[0], 9, point[1]);
                        var state = level.getBlockState(p);
                        check(state.isAir() != flak, "east rim " + p + " " + label + " " + state);
                        if (flak) {
                            var mirror = site.at(47 - point[0], 9, point[1]);
                            check(state == roof.get(mirror) && !state.getCollisionShape(level, p).isEmpty()
                                    && level.getBlockState(p.below()).isCollisionShapeFullBlock(level, p.below()), "rim geometry " + p);
                            check(!plan.matches(site, p, state), "scenery in structural repair");
                        }
                    }
                    var plate = site.at(40, 9, 38);
                    if (variant == Outposts.KASBAH) {
                        check(level.isEmptyBlock(plate), "rear approach " + label);
                    } else {
                        check(level.getBlockState(plate).is(Blocks.IRON_TRAPDOOR)
                                && plan.matches(site, plate, level.getBlockState(plate)), "plate repair " + label);
                    }
                    for (int x : new int[]{7, 40}) {
                        check(level.getBlockState(site.at(x, 9, 45)).isAir() == (x == 40 && !flak), "front " + label);
                        for (int z = 41; z <= 46; z++)
                            check(level.isEmptyBlock(site.at(x, 10, z)), "shot clearance " + label);
                    }
                    for (int x = 39; x <= 45; x++)
                        for (int y = 9; y <= 10; y++)
                            check(level.isEmptyBlock(site.at(x, y, 39)), "ladder approach " + label);
                    for (int x = 38; x <= 42; x++)
                        for (int z = 40; z <= 43; z++)
                            for (int y = 9; y <= 12; y++)
                                check(level.isEmptyBlock(site.at(x, y, z)), "gun clearance " + label);
                    if (reopened && flak) {
                        var edit = site.at(40, 9, 45);
                        level.setBlock(edit, Blocks.GOLD_BLOCK.defaultBlockState(), 18);
                        level.setBlock(site.at(39, 9, 45), Blocks.AIR.defaultBlockState(), 18);
                        OutpostScenery.install(level, site);
                        check(level.getBlockState(edit).is(Blocks.GOLD_BLOCK) && level.isEmptyBlock(site.at(39, 9, 45)),
                                "saved deck rewritten");
                    }
                    for (int version = 0; version < 3; version++) {
                        var old = new OutpostProfile(version, 1, region, 3, true, Optional.empty());
                        json.add("profile", OutpostProfile.CODEC.encodeStart(JsonOps.INSTANCE, old).getOrThrow());
                        var legacy = Site.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
                        check(RegionalScenery.plan(level, legacy).stream().noneMatch(c -> c.x() == 40 && c.z() == 45
                                && c.y() == 9), "legacy rim " + version);
                    }
                }
            }
        }
        LOG.info("Mixed east decks passed {} cases reopened={}", index, reopened);
    }


    private static void palettes(ServerLevel level) {
        for (int variant = 1; variant <= Outposts.STOCKADE; variant++) {
            var plan = new OutpostRepairPlan(level, variant, 3, null);
            check(plan.hasCore(), "v3 command " + variant);
            var raw = new Site(BlockPos.ZERO, Rotation.CLOCKWISE_90, Map.of(), false, 0, 0, variant, Map.of());
            var baseline = plan.blueprint(raw);
            var json = Site.CODEC.encodeStart(JsonOps.INSTANCE, raw).getOrThrow().getAsJsonObject();
            for (var region : OutpostRegion.values()) {
                var profile = new OutpostProfile(3, 77L * variant, region, 3, true, Optional.empty());
                json.add("profile", OutpostProfile.CODEC.encodeStart(JsonOps.INSTANCE, profile).getOrThrow());
                var site = Site.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
                check(site.variant == variant && site.profile.equals(profile), "saved family " + variant);
                site.decorPending = false;
                int ground = 0, detail = 0;
                for (var cell : plan.blueprint(site).entrySet()) {
                    var pos = cell.getKey();
                    var state = cell.getValue();
                    if (baseline.get(pos) == state) continue;
                    check(!state.hasBlockEntity() && plan.matches(site, pos, state)
                            && !plan.matches(site, pos, Blocks.GOLD_BLOCK.defaultBlockState()), "repair " + pos);
                    if (pos.getY() == 0) ground++;
                    else detail++;
                }
                boolean neutral = region == OutpostRegion.PLAINS || region == OutpostRegion.OTHER;
                check(neutral ? ground + detail == 0 : ground > 0 && detail > 0, "skin " + variant + " " + region);
            }
        }
        LOG.info("REGIONAL 84 palettes and rotated repair plans passed");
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
            var inland = t.battery(main.getBoundingBox().getCenter(), main.getBoundingBox(), main.getPosition(), main.getRotation(), false);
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
        var fit = cliff ? Optional.<CoastalTerrain.Fit>empty() : terrain.battery(center, main.getBoundingBox(),
                main.getPosition(), main.getRotation(), profile.family() == Outposts.AIRFIELD);
        var layout = CoastalBatteryLayout.CASEMATES;
        var coast = fit.map(f -> new Battery(f.origin(), f.rotation(), layout.template()));
        LOG.info("REGIONAL profile region={} relief={} dry={} family={} coast={}", profile.region(), profile.relief(),
                profile.dry(), Outposts.variantName(profile.family()), coast);
        if (real.seed().equals("481924")) {
            // Plains inland negative from the terrain search: eligible terrain must not produce a battery.
            var plains = new BlockPos(3816, 67, -9960);
            var p = terrain.survey(plains, 1L, Optional.empty());
            var box = net.minecraft.world.level.levelgen.structure.BoundingBox.fromCorners(
                    plains.offset(-24, 0, -24), plains.offset(23, 24, 23));
            var none = terrain.battery(plains, box, plains.offset(-24, 0, -24), Rotation.NONE, false);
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
        check(site.profile.version() == (cliff ? 2 : 3) && site.profile.region() == real.region(), "saved profile " + site.profile);
        check(variant == (cliff ? Outposts.CLIFF : profile.family()), "wrong placed family " + id);
        check(site.profile.battery().equals(coast), "wrong saved battery");
        check(site.profile.seed() == profile.seed() && site.profile.relief() == profile.relief()
                && site.profile.dry() == profile.dry(), "saved survey " + site.profile);
        check(start.getPieces().size() == (cliff ? 2 : fit.map(f -> f.support().isEmpty() ? 2 : 3).orElse(1)), "wrong piece count");
        check(((OutpostGeneration.Marker)(Object) start).jeg$clearPorts() == coast.isPresent(), "port marker");
        if (coast.isPresent()) {
            var codec = StructurePieceSerializationContext.fromLevel(level);
            var old = start.createTag(codec, start.getChunkPos());
            check(old.getIntOr("jeg:port_clearance", 0) == 1, "saved clearance");
            old.remove("jeg:port_clearance");
            var historical = net.minecraft.world.level.levelgen.structure.StructureStart.loadStaticStart(codec, old, level.getSeed());
            check(historical != null && !((OutpostGeneration.Marker)(Object) historical).jeg$clearPorts(), "old casemates");
            var blocked = coast.get().at(5, 5, 19);
            level.getChunkAt(blocked);
            if (prior == null) {
                var area = new OutpostGeneration.PortArea(coast.get().origin(), coast.get().rotation());
                for (int z = 16; z <= 31; z++) for (int x = 0; x < 33; x++) for (int y = 2; y <= 6; y++) {
                    var pos = coast.get().at(x, y, z);
                    if (area.contains(pos)) {
                        var state = level.getBlockState(pos);
                        check(!state.is(net.minecraft.tags.BlockTags.LEAVES), "generated leaves " + pos);
                        if (!state.isAir()) LOG.info("PORT non-air {} {}", pos, state);
                    }
                }
                check(level.isEmptyBlock(blocked), "Taiga west sight " + level.getBlockState(blocked));
                sights(level, coast.get(), "battery-first");
                level.setBlockAndUpdate(blocked, Blocks.GOLD_BLOCK.defaultBlockState());
            } else {
                check(level.getBlockState(blocked).is(Blocks.GOLD_BLOCK), "port edit lost");
                var stop = firstBlock(level, new Vec3(4380.5, 73.1601, -8536.5554), new Vec3(4391.5, 62.8, -8438.1));
                check(blocked.equals(stop), "port wall did not stop west ray " + stop);
                level.removeBlock(blocked, false);
                sights(level, coast.get(), "reopened");
            }
            LOG.info("PORT west {} clearance and historical marker checked, reopened={}", blocked, prior != null);
            var piece = (PoolElementStructurePiece) start.getPieces().get(1);
            check(((SinglePoolElement) piece.getElement()).getTemplateLocation().equals(layout.template())
                    && piece.getRotation() == coast.get().rotation() && piece.getPosition().equals(coast.get().origin()),
                    "battery ID or transform");
            check(!piece.getBoundingBox().intersects(main.getBoundingBox()), "battery overlaps main piece");
            var wall = start.getPieces().get(2);
            var tag = wall.createTag(StructurePieceSerializationContext.fromLevel(level));
            check(tag.getBooleanOr("FillOnly", false) && !wall.isCloseToChunk(
                    net.minecraft.world.level.ChunkPos.containing(wall.getBoundingBox().getCenter()),
                    net.minecraft.world.level.levelgen.Beardifier.BEARD_KERNEL_RADIUS), "seawall distorts shoreline");
            for (var landing : CoastalTerrain.landings(piece.getPosition(), piece.getRotation())) {
                check(level.getBlockState(landing.above(2)).isSolid(), "unsupported battery landing " + landing);
            }
            for (var mount : layout.mounts()) {
                var pad = coast.get().at(mount.position());
                check(level.getBlockState(pad.below()).isSolid() && level.isEmptyBlock(pad), "battery pad " + pad);
            }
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
