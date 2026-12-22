package ttv.migami.jeg.outpost;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.Mk42Entity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.projectile.ShellEntity;

/**
 * Real generated Pillager outpost batteries (natural seeds) against a Survival Hard player who approaches without any
 * scripted aim, forced impact or manual trigger. Evidence classes are tagged REAL (generated site, natural fire),
 * CONTROL (generated site, expected silence) and SCRIPTED (movement of a probe aircraft only).
 */
public final class OutpostNavalDefenceClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final Field TARGET = field(VehicleEntity.class, "outpostFireTarget");
    private static final Field LAUNCHER = field(ShellEntity.class, "launcherId");
    private static final Field OWNER = field(ShellEntity.class, "ownerId");
    private static final Field SCALE = field(ShellEntity.class, "damageScale");

    private enum Kind { BOAT, FOOT, LAV, HELI, EMPTY_BOAT, CREATIVE_BOAT, CREATIVE_FOOT, BEHIND_FOOT, STILL_BOAT }

    /** One generated site. Results, lanes and FIRED are keyed by {@link #id()} so two sites on one seed stay independent. */
    private record Real(String seed, int cx, int cz, BlockPos origin, boolean coast, String[] keys, boolean dry) {
        String id() { return seed + "@" + cx + "," + cz; }
    }

    /** The three-casemate coast battery (CoastalBatteryLayout.CASEMATES): each gun has its own narrow arc. */
    private static final String[] CASEMATES = {"mk42_coast_w", "mk42_coast_c", "mk42_coast_e"};

    private static final Real[] REAL = {
            // Taiga field yard, casemate battery at (4375,67,-8554) rotation NONE.
            new Real("481924", 274, -537, new BlockPos(4414, 71, -8561), true, CASEMATES, false),
            // Savanna yard (variant 7), casemate battery at (2825,68,3800) rotation CLOCKWISE_90, found by scanning withPack starts.
            new Real("875137", 178, 239, new BlockPos(2831, 87, 3792), true, CASEMATES, false),
            // Meadow field yard with no usable coast: must generate as a dry inland yard without a battery or Mk42.
            new Real("875137", 131, -372, new BlockPos(2126, 103, -5936), false, new String[0], true),
            new Real("2185847", -73, 646, new BlockPos(-1100, 67, 10384), false, new String[]{"mk42_w", "mk42_e"}, false)
    };

    private static final Map<String, List<Integer>> LANES = new HashMap<>();
    private static final Map<String, Integer> LANE_USE = new HashMap<>();
    private static Trial active;
    private static final Map<String, Integer> HITS = new LinkedHashMap<>();
    private static final Map<String, Integer> MOUNT_HITS = new LinkedHashMap<>();
    private static final List<String> FAILURES = new ArrayList<>();

    @Override
    public void runTest(ClientGameTestContext context) {
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            if (active != null && level == active.level) active.tick();
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (active != null && entity == active.player) active.damage(source, amount);
            return true;
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (active != null && entity == active.player) active.after(source, base, taken, blocked);
        });
        String only = System.getenv("JEG_NAVAL_SEEDS");
        for (Real real : REAL) {
            if (only != null && !selected(only, real)) continue;
            if (real.dry()) { dryFallback(context, real); continue; }
            resetLanes();
            TestWorldSave save;
            Map<String, String> crews = Map.of();
            try (var world = context.worldBuilder().setUseConsistentSettings(false)
                    .adjustSettings(ui -> ui.setSeed(real.seed())).create()) {
                save = world.getWorldSave();
                var server = world.getServer();
                server.runCommand("difficulty hard");
                server.runCommand("gamerule spawn_mobs true");
                server.runCommand("time set noon");
                server.runCommand("gamerule advance_time false");
                server.runOnServer(s -> s.overworld().getChunk(real.cx(), real.cz()));
                if (real.coast()) {
                    run(context, server, real, Kind.BOAT, "fresh", true, CASEMATES[1]);
                    crews = crewPairs(context, server, real);
                } else runLand(context, server, real, Kind.FOOT, "fresh");
            }
            resetLanes();
            try (var world = save.open()) {
                var server = world.getServer();
                server.runCommand("difficulty hard");
                server.runCommand("gamerule spawn_mobs true");
                server.runCommand("time set noon");
                server.runCommand("gamerule advance_time false");
                if (real.coast()) {
                    // Identity across the actual reopen, read before any post-reopen trial.
                    var after = crewPairs(context, server, real);
                    LOG.info("[naval-defence] {} gun/gunner pairs before reopen {} after {}", real.id(), crews, after);
                    if (crews.size() != real.keys().length || !crews.equals(after))
                        FAILURES.add(real.id() + ": gun/gunner identity changed across reopen, before " + crews + " after " + after);
                    // In-range controls on one lane and spot: two ineligible boats, then the same spot with a Survival rider.
                    run(context, server, real, Kind.EMPTY_BOAT, "reload-control", false, CASEMATES[1]);
                    run(context, server, real, Kind.CREATIVE_BOAT, "reload-control", false, CASEMATES[1]);
                    run(context, server, real, Kind.STILL_BOAT, "reload-control-positive", true, CASEMATES[1]);
                    // The wall below is placed after the reopen; it does not test an edit persisted through a reload.
                    run(context, server, real, Kind.BOAT, "reload-wall", true, CASEMATES[1]);
                    // Each flank casemate on its own approach inside its own arc.
                    run(context, server, real, Kind.BOAT, "reload", true, CASEMATES[0]);
                    run(context, server, real, Kind.BOAT, "reload", true, CASEMATES[2]);
                } else {
                    run(context, server, real, Kind.CREATIVE_FOOT, "reload-control", false);
                    run(context, server, real, Kind.BEHIND_FOOT, "reload-control", false);
                    run(context, server, real, Kind.HELI, "reload", true);
                }
            }
            if (!real.coast()) {
                pristineApproach(context, real, Kind.FOOT);
                pristineApproach(context, real, Kind.LAV);
            }
        }
        if (only == null || only.contains("synthetic")) synthetic(context);
        for (Real real : REAL) {
            if (only != null && !selected(only, real)) continue;
            for (String k : real.keys()) if (!FIRED.contains(real.id() + " " + k)) FAILURES.add(real.id() + ": mount " + k + " never fired in any trial");
        }
        LOG.info("[naval-defence] SUITE mounts that fired {} hits by category {} per mount {} failures {}", FIRED, HITS, MOUNT_HITS, FAILURES);
        if (!FAILURES.isEmpty()) throw new AssertionError(FAILURES.toString());
        if (only != null) { LOG.info("[naval-defence] COMPLETE (filtered: {})", only); return; }
        check(HITS.getOrDefault("BOAT", 0) > 0 && HITS.getOrDefault("FOOT", 0) > 0 && HITS.getOrDefault("LAV", 0) > 0,
                "a target category was never hit: " + HITS);
        LOG.info("[naval-defence] COMPLETE");
    }

    // ------------------------------------------------------------------ one approach

    private static final Set<String> FIRED = new HashSet<>();
    private static boolean stalledRetry;

    /** JEG_NAVAL_SEEDS: space separated seeds (every site on it) or site ids such as 875137@178,239. */
    private static boolean selected(String only, Real real) {
        var tokens = List.of(only.trim().split("\\s+"));
        return tokens.contains(real.seed()) || tokens.contains(real.id());
    }

    private static void resetLanes() {
        LANES.clear();
        LANE_USE.clear();
    }

    // One explosion can cut through all surveyed approaches. Save and reopen uncratered terrain per land trial.
    private void pristineApproach(ClientGameTestContext context, Real real, Kind kind) {
        resetLanes();
        TestWorldSave save;
        Map<String, UUID> guns = new HashMap<>();
        try (var world = context.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(ui -> ui.setSeed(real.seed())).create()) {
            save = world.getWorldSave();
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty hard");
            server.runCommand("gamerule spawn_mobs true");
            server.runCommand("time set noon");
            server.runCommand("gamerule advance_time false");
            var center = server.computeOnServer(s -> {
                var level = s.overworld();
                level.getChunk(real.cx(), real.cz());
                return OutpostSites.get(level).all.get(real.origin()).center;
            });
            server.runCommand("tp @a " + center.getX() + " " + (center.getY() + 30) + " " + center.getZ());
            for (int i = 0; i < 80 && guns.size() < real.keys().length; i++) {
                context.waitTicks(5);
                server.runOnServer(s -> {
                    var level = s.overworld();
                    var site = OutpostSites.get(level).all.get(real.origin());
                    for (var key : real.keys()) {
                        UUID id = site.assets.get(key);
                        if (id != null && level.getEntity(id) instanceof Mk42Entity gun
                                && gun.getControllingPassenger() instanceof Pillager p && p.isAlive()) guns.put(key, id);
                    }
                });
            }
            check(guns.size() == real.keys().length, "pristine approach missing seated guns " + guns);
        }
        try (var world = save.open()) {
            var server = world.getServer();
            server.runOnServer(s -> {
                var level = s.overworld();
                level.getChunk(real.cx(), real.cz());
                var site = OutpostSites.get(level).all.get(real.origin());
                check(site.staffed && site.assets.entrySet().containsAll(guns.entrySet()), "lost staffed guns " + guns);
                LOG.info("[naval-defence] {} {} pristine reload retained staffed guns {}", real.id(), kind, guns);
            });
            runLand(context, server, real, kind, "reload");
        }
    }

    /** Land trials that stall on terrain before the target is in range are logged and repeated on the next lane (max 3). */
    private void runLand(ClientGameTestContext context, TestServerContext server, Real real, Kind kind, String phase) {
        for (int attempt = 1; attempt <= 3; attempt++) {
            retriesLeft = attempt < 3;
            stalledRetry = false;
            run(context, server, real, kind, phase, true, null);
            if (!stalledRetry) break;
            LOG.info("[naval-defence] {} {} {} attempt {} invalid or stalled before engagement; trying next lane", real.id(), kind, phase, attempt);
        }
        retriesLeft = false;
    }

    private static boolean retriesLeft;

    private void run(ClientGameTestContext context, TestServerContext server, Real real, Kind kind, String phase, boolean fires) {
        run(context, server, real, kind, phase, fires, null);
    }

    /** Mount key to "gun UUID/seated gunner UUID", once every casemate is loaded and crewed (or after 400 ticks). */
    private Map<String, String> crewPairs(ClientGameTestContext context, TestServerContext server, Real real) {
        for (BlockPos g : server.computeOnServer(s -> gunPositions(s.overworld(), real))) {
            server.runCommand("forceload add " + (g.getX() - 16) + " " + (g.getZ() - 16) + " " + (g.getX() + 16) + " " + (g.getZ() + 16));
        }
        Map<String, String> pairs = new LinkedHashMap<>();
        for (int i = 0; i < 80 && pairs.size() < real.keys().length; i++) {
            context.waitTicks(5);
            server.runOnServer(s -> {
                var level = s.overworld();
                var site = OutpostSites.get(level).all.get(real.origin());
                if (site == null) return;
                for (String key : real.keys()) {
                    UUID id = site.assets.get(key);
                    if (id != null && level.getEntity(id) instanceof Mk42Entity gun
                            && gun.getControllingPassenger() instanceof Pillager p && p.isAlive()) pairs.put(key, id + "/" + p.getUUID());
                }
            });
        }
        server.runCommand("forceload remove all");
        return pairs;
    }

    /** Range for the stationary boats: inside the focus gun's clear band, over the surveyed open sea and inside 160. */
    private static int controlRange(ServerLevel level, BlockPos gun, float face, int angle) {
        Band b = band(level, gun, face, angle);
        int last = b.from() + b.both() - BAND_STEP;
        int range = Math.min(last, Math.max(OPEN_SEA + 6, b.from() + (b.both() - BAND_STEP) / 2));
        return b.both() > 0 && range >= OPEN_SEA && range <= 150 ? range : -1;
    }

    /** A yard with no usable coast (some water may be near): the site generates with no battery, battery layout or Mk42 mount. */
    private void dryFallback(ClientGameTestContext context, Real real) {
        try (var world = context.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(ui -> ui.setSeed(real.seed())).create()) {
            var server = world.getServer();
            String result = server.computeOnServer(s -> {
                var level = s.overworld();
                level.getChunk(real.cx(), real.cz());
                var site = OutpostSites.get(level).all.get(real.origin());
                if (site == null) return "no site at " + real.origin() + " (known " + OutpostSites.get(level).all.keySet() + ")";
                long mk42 = OutpostDefences.mounts(site).stream().filter(m -> m.kind() == OutpostDefences.Kind.MK42).count();
                int water = 0, columns = 0;
                for (int dx = -96; dx <= 96; dx += 8) for (int dz = -96; dz <= 96; dz += 8) {
                    int x = site.center.getX() + dx, z = site.center.getZ() + dz;
                    level.getChunk(x >> 4, z >> 4);
                    int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
                    columns++;
                    if (level.getFluidState(new BlockPos(x, top - 1, z)).is(net.minecraft.tags.FluidTags.WATER)) water++;
                }
                LOG.info("[naval-defence] {} DRY FALLBACK site variant={} region={} version={} battery={} layout={} mounts={} mk42={} waterColumns={}/{} (r96)",
                        real.id(), site.variant, site.profile.region(), site.profile.version(), site.profile.battery(),
                        site.profile.batteryLayout().map(l -> l.template().toString()).orElse("none"),
                        OutpostDefences.mounts(site).stream().map(OutpostDefences.Mount::key).toList(), mk42, water, columns);
                if (site.profile.battery().isPresent() || site.profile.batteryLayout().isPresent() || mk42 != 0)
                    return "dry inland yard generated a coast battery " + site.profile.battery() + " mk42=" + mk42;
                return null;
            });
            if (result != null) FAILURES.add(real.id() + " dry fallback: " + result);
        }
    }

    private void run(ClientGameTestContext context, TestServerContext server, Real real, Kind kind, String phase, boolean fires, String focus) {
        server.runCommand("gamemode creative @a");
        server.runCommand("forceload remove all");
        Spec spec = server.computeOnServer(s -> plan(s.overworld(), real, kind, phase, focus));
        if (spec == null) {
            FAILURES.add(real.id() + " " + kind + " " + phase + (focus == null ? "" : " " + focus) + ": no site/plan");
            return;
        }
        server.runCommand("forceload add " + (spec.start.getX() - 24) + " " + (spec.start.getZ() - 24) + " "
                + (spec.start.getX() + 24) + " " + (spec.start.getZ() + 24));
        for (BlockPos g : server.computeOnServer(s -> gunPositions(s.overworld(), real)))
            server.runCommand("forceload add " + (g.getX() - 16) + " " + (g.getZ() - 16) + " " + (g.getX() + 16) + " " + (g.getZ() + 16));
        for (int i = 0; i < 400 && !server.computeOnServer(s -> s.overworld().getChunkSource().hasChunk(spec.start.getX() >> 4, spec.start.getZ() >> 4)); i++)
            context.waitTick();
        context.waitTicks(20);
        if (!server.computeOnServer(s -> begin(s.overworld(), spec))) {
            if (retriesLeft) stalledRetry = true;
            else FAILURES.add(real.id() + " " + kind + " " + phase + ": no clear start");
            return;
        }
        context.waitTicks(40);
        LOG.info("[naval-defence] {} {} {} client sees ride={} pos={}", real.id(), kind, phase,
                context.computeOnClient(mc -> mc.player == null ? null : String.valueOf(mc.player.getVehicle())),
                context.computeOnClient(mc -> mc.player == null ? null : mc.player.position()));
        boolean walking = kind == Kind.BOAT || kind == Kind.LAV || kind == Kind.FOOT || kind == Kind.CREATIVE_FOOT || kind == Kind.BEHIND_FOOT;
        boolean hop = kind == Kind.FOOT || kind == Kind.BEHIND_FOOT;
        if (walking) context.getInput().holdKey(o -> o.keyUp);
        if (hop) context.getInput().holdKey(o -> o.keyJump);
        for (int t = 0; t < spec.maxTicks; t += 5) {
            if (kind == Kind.HELI) {
                // The pilot's client owns the aircraft's position, so the scripted inbound flight is applied there.
                for (int i = 0; i < 5; i++) {
                    context.runOnClient(mc -> {
                        var v = mc.player == null ? null : mc.player.getVehicle();
                        if (v != null) {
                            v.setNoGravity(true);
                            Vec3 p = v.position();
                            v.setPos(p.x + spec.heading.x * 0.4, p.y, p.z + spec.heading.z * 0.4);
                            v.setDeltaMovement(spec.heading.x * 0.4, 0, spec.heading.z * 0.4);
                        }
                    });
                    context.waitTick();
                }
            } else {
                context.waitTicks(5);
            }
            if (server.computeOnServer(s -> active.done())) break;
        }
        if (walking) context.getInput().releaseKey(o -> o.keyUp);
        if (hop) context.getInput().releaseKey(o -> o.keyJump);
        server.runOnServer(s -> finish(s.overworld(), fires));
        context.waitTicks(10);
    }

    private static List<BlockPos> gunPositions(ServerLevel level, Real real) {
        var site = OutpostSites.get(level).all.get(real.origin());
        List<BlockPos> list = new ArrayList<>();
        if (site != null) for (var m : OutpostDefences.mounts(site)) if (m.kind() == OutpostDefences.Kind.MK42) list.add(m.pos(site));
        return list;
    }

    private record Spec(Real real, Kind kind, String phase, BlockPos start, Vec3 heading, float yaw, int maxTicks, Set<String> keys, String focus) {
        String tag() { return real.id() + " " + kind + " " + phase + (focus == null ? "" : " " + focus); }
    }

    /** Mount facing as an entity yaw (OutpostDefences.deploy). */
    private static float facing(OutpostSites.Site site, OutpostDefences.Mount m) {
        return m.yaw() + m.rotation(site).ordinal() * 90F;
    }

    private static final int OPEN_SEA = 54; // CoastalTerrain guarantees open sea by local z64; the guns stand at z10.

    private static final double BOAT_CENTRE_Y = 62.8; // an oak boat afloat at sea level 63, as logged in the trials
    private static final int BAND_STEP = 4;

    /**
     * Longest run of ranges (blocks from the gun, inside the AI's 14 to 160) at which a boat afloat on this bearing is clear
     * of blocks over the whole ray. REST is the muzzle at rest, which acquisition sights from; LAID is the muzzle trained and
     * elevated on the boat, which needs the port's 8 degree pitch. BOTH is what a crew can acquire and then fire on.
     */
    private record Band(int rest, int laid, int both, int from, String restBlock, String laidLimits) {}

    private static Band band(ServerLevel level, BlockPos gun, float face, float offset) {
        Vec3 base = new Vec3(gun.getX() + 0.5, gun.getY(), gun.getZ() + 0.5);
        Vec3 ahead = Vec3.directionFromRotation(0, face), dir = Vec3.directionFromRotation(0, face + offset);
        double trunnionOut = 0.5175, barrel = CoastalTerrain.MUZZLE_OUT - trunnionOut; // Mk42Entity.TRUNNION
        Vec3 rest = base.add(ahead.scale(CoastalTerrain.MUZZLE_OUT)).add(0, CoastalTerrain.MUZZLE_UP, 0);
        // Load every chunk the rays can cross first, with a block to spare each side.
        BlockPos far = BlockPos.containing(base.add(dir.scale(CoastalTerrain.GUN_RANGE + 1)));
        for (int cx = (Math.min(gun.getX(), far.getX()) - 1) >> 4; cx <= (Math.max(gun.getX(), far.getX()) + 1) >> 4; cx++)
            for (int cz = (Math.min(gun.getZ(), far.getZ()) - 1) >> 4; cz <= (Math.max(gun.getZ(), far.getZ()) + 1) >> 4; cz++)
                level.getChunk(cx, cz);
        int[] run = new int[3], longest = new int[3];
        int from = -1;
        String block = "-", laidBlock = "-";
        int pitched = 0, obstructed = 0;
        for (int range = (int) CoastalTerrain.GUN_MIN_RANGE + 2; range <= CoastalTerrain.GUN_RANGE; range += BAND_STEP) {
            Vec3 boat = new Vec3(base.x + dir.x * range, BOAT_CENTRE_Y, base.z + dir.z * range);
            BlockPos cell = BlockPos.containing(boat.x, 62, boat.z);
            check(level.hasChunksAt(BlockPos.containing(rest), cell), "unloaded sight ray " + gun + " -> " + cell);
            boolean afloat = level.getFluidState(cell).is(net.minecraft.tags.FluidTags.WATER) && level.isEmptyBlock(cell.above());
            double lay = CoastalTerrain.elevation(range - CoastalTerrain.MUZZLE_OUT, boat.y - rest.y);
            Vec3 laid = base.add(dir.scale(trunnionOut + barrel * Math.cos(Math.toRadians(lay))))
                    .add(0, CoastalTerrain.MUZZLE_UP + barrel * Math.sin(Math.toRadians(lay)), 0);
            BlockPos hit = blockBetween(level, rest, boat);
            if (hit != null && block.equals("-")) block = level.getBlockState(hit).getBlock() + "@" + hit.toShortString() + "/r" + range;
            boolean restClear = afloat && hit == null;
            boolean pitch = Math.abs(lay) <= CoastalTerrain.PORT_PITCH;
            BlockPos laidHit = pitch ? blockBetween(level, laid, boat) : null;
            if (!pitch) pitched++;
            if (laidHit != null && obstructed++ == 0) laidBlock = level.getBlockState(laidHit).getBlock() + "@" + laidHit.toShortString() + "/r" + range;
            boolean laidClear = afloat && pitch && laidHit == null;
            boolean[] ok = {restClear, laidClear, restClear && laidClear};
            for (int i = 0; i < 3; i++) {
                run[i] = ok[i] ? run[i] + BAND_STEP : 0;
                if (run[i] > longest[i]) {
                    longest[i] = run[i];
                    if (i == 2) from = range - run[i] + BAND_STEP;
                }
            }
        }
        return new Band(longest[0], longest[1], longest[2], from, block,
                "pastPitch=" + pitched + " blocked=" + obstructed + " firstLaidBlock=" + laidBlock);
    }

    private static BlockPos blockBetween(ServerLevel level, Vec3 from, Vec3 to) {
        var hit = level.clip(new net.minecraft.world.level.ClipContext(from, to, net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE, net.minecraft.world.phys.shapes.CollisionContext.empty()));
        return hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS ? null : hit.getBlockPos();
    }

    /**
     * Diagnostic only: blocks on the first {@link #OPEN_SEA} blocks of the nominal bore trained on this bearing, for boats at
     * four ranges. The ray is cut there and the real gun may still be at rest, so this does not prove a gun can or cannot fire.
     */
    static String obstruction(ServerLevel level, BlockPos gun, Vec3 dir) {
        Vec3 muzzle = new Vec3(gun.getX() + 0.5, gun.getY(), gun.getZ() + 0.5)
                .add(dir.scale(CoastalTerrain.MUZZLE_OUT)).add(0, CoastalTerrain.MUZZLE_UP, 0);
        StringBuilder blocked = new StringBuilder();
        for (int range : new int[]{150, 120, 90, 60}) {
            Vec3 boat = new Vec3(gun.getX() + 0.5 + dir.x * range, 63 + CoastalTerrain.BOAT_Y, gun.getZ() + 0.5 + dir.z * range);
            // Only the near shore can carry blocks; the rest is the surveyed open sea.
            Vec3 end = muzzle.add(boat.subtract(muzzle).scale((OPEN_SEA - CoastalTerrain.MUZZLE_OUT) / (range - CoastalTerrain.MUZZLE_OUT)));
            var hit = level.clip(new net.minecraft.world.level.ClipContext(muzzle, end, net.minecraft.world.level.ClipContext.Block.COLLIDER,
                    net.minecraft.world.level.ClipContext.Fluid.NONE, net.minecraft.world.phys.shapes.CollisionContext.empty()));
            if (hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS)
                blocked.append(blocked.isEmpty() ? "" : ";").append('r').append(range).append('=').append(level.getBlockState(hit.getBlockPos()).getBlock())
                        .append('@').append(hit.getBlockPos().toShortString());
        }
        return blocked.isEmpty() ? null : blocked.toString();
    }

    /**
     * Casemate approach: a radial sea lane toward one named gun, at a bearing inside that gun's own half arc, surveyed for
     * open deep water (no land or shoal) from {@link #OPEN_SEA} out to the start, and for sight from the gun's own muzzle.
     * When water is open but no bearing is in sight the trial still runs, so an obstructed port fails as "never fired".
     */
    private static Spec planCasemate(ServerLevel level, Real real, OutpostSites.Site site, Kind kind, String phase, String focus) {
        var mount = OutpostDefences.mounts(site).stream().filter(m -> m.key().equals(focus)).findFirst().orElse(null);
        if (mount == null) {
            LOG.info("[naval-defence] {} no mount {} in layout {} battery {}", real.id(), focus,
                    OutpostDefences.mounts(site).stream().map(OutpostDefences.Mount::key).toList(), site.profile.battery());
            return null;
        }
        BlockPos gun = mount.pos(site);
        float face = facing(site, mount);
        final int d = 185;
        String cacheKey = real.id() + " " + focus;
        List<Integer> cached = LANES.get(cacheKey);
        int angle;
        if (cached != null) {
            angle = cached.getFirst();
        } else {
            StringBuilder lanes = new StringBuilder();
            Integer found = null, wet = null;
            int limit = (int) Math.floor(mount.arc()) - 2;
            int best = 0;
            StringBuilder bands = new StringBuilder();
            for (int a = -(int) mount.arc(); a <= (int) mount.arc(); a++) {
                Band b = band(level, gun, face, a);
                bands.append(a).append("deg[rest=").append(b.rest()).append(" laid=").append(b.laid()).append(" both=").append(b.both())
                        .append(" from=").append(b.from()).append(" firstRestBlock=").append(b.restBlock()).append(' ').append(b.laidLimits()).append("] ");
            }
            LOG.info("[naval-defence] {} {} USABLE BANDS (whole-degree samples, not continuous arc; longest contiguous blocks of range in 4-block steps, boat height, full rays, chunks loaded) {}", real.id(), focus, bands);
            for (int a : new int[]{0, 2, -2, 4, -4, 6, -6, 7, -7}) {
                boolean eligible = Math.abs(a) <= limit; // the edge bearings are measured, not sailed
                Vec3 dir = Vec3.directionFromRotation(0, face + a);
                int blocked = 0, first = -1;
                for (int dd = OPEN_SEA; dd <= d; dd += 3) {
                    int bx = (int) Math.floor(gun.getX() + 0.5 + dir.x * dd), bz = (int) Math.floor(gun.getZ() + 0.5 + dir.z * dd);
                    level.getChunk(bx >> 4, bz >> 4);
                    int topY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz);
                    int floor = level.getHeight(Heightmap.Types.OCEAN_FLOOR, bx, bz);
                    boolean water = level.getFluidState(new BlockPos(bx, topY - 1, bz)).is(net.minecraft.tags.FluidTags.WATER);
                    if (!(water && topY == 63 && topY - floor >= 3)) { if (blocked++ == 0) first = dd; }
                }
                lanes.append(a).append("deg:").append(blocked).append(blocked > 0 ? "@d" + first : "").append(' ');
                String sight = obstruction(level, gun, dir);
                lanes.append("nominalBoreFirst54=").append(sight == null ? "clear " : sight + " ");
                if (eligible && blocked == 0 && wet == null) wet = a;
                // First bearing with the band the shore fit promises (MIN_ENGAGE), else the longest there is.
                int usable = eligible && blocked == 0 ? band(level, gun, face, a).both() : 0;
                if (usable > best && best < CoastalTerrain.MIN_ENGAGE) { best = usable; found = a; }
            }
            LOG.info("[naval-defence] {} {} casemate lane survey gun={} facing={} halfArc={} (bearingOffset:blockedSamples) {} -> {}",
                    real.id(), focus, gun, face, mount.arc(), lanes, found);
            if (wet == null) return null;
            if (found == null) LOG.info("[naval-defence] {} {} NO USABLE BAND on any surveyed bearing; running the open-water lane {} anyway", real.id(), focus, wet);
            angle = found == null ? wet : found;
            LANES.put(cacheKey, List.of(angle));
        }
        // The west gun's original failed shot was on its centreline; a corrected build must pass there, not on a side lane.
        if (real.id().equals("481924@274,-537") && focus.equals("mk42_coast_w") && angle != 0)
            FAILURES.add(real.id() + " " + focus + ": centreline no longer chosen, bearing " + angle);
        Vec3 dir = Vec3.directionFromRotation(0, face + angle);
        boolean still = kind == Kind.EMPTY_BOAT || kind == Kind.CREATIVE_BOAT || kind == Kind.STILL_BOAT;
        int range = still ? controlRange(level, gun, face, angle) : d;
        if (range < 0) return null;
        BlockPos start = new BlockPos((int) Math.floor(gun.getX() + 0.5 + dir.x * range), 63, (int) Math.floor(gun.getZ() + 0.5 + dir.z * range));
        Vec3 heading = new Vec3(-dir.x, 0, -dir.z);
        float yaw = (float) Math.toDegrees(Math.atan2(-heading.x, heading.z));
        LOG.info("[naval-defence] {} {} {} {} lane bearing offset {} start {} heading yaw {}", real.id(), kind, phase, focus, angle, start, yaw);
        int max = kind == Kind.BOAT ? 2600 : kind == Kind.STILL_BOAT ? 600 : 400;
        return new Spec(real, kind, phase, start, heading, yaw, max, new HashSet<>(List.of(real.keys())), focus);
    }

    private static Spec plan(ServerLevel level, Real real, Kind kind, String phase, String focus) {
        level.getChunk(real.cx(), real.cz());
        var site = OutpostSites.get(level).all.get(real.origin());
        if (site == null) {
            LOG.info("[naval-defence] {} no site at {}; known sites {}", real.id(), real.origin(), OutpostSites.get(level).all.keySet());
            return null;
        }
        if (focus != null) return planCasemate(level, real, site, kind, phase, focus);
        double mx = 0, mz = 0;
        OutpostDefences.Mount ref = null;
        int n = 0;
        BlockPos axis = BlockPos.ZERO;
        for (var mount : OutpostDefences.mounts(site)) {
            if (mount.kind() != OutpostDefences.Kind.MK42) continue;
            BlockPos p = mount.pos(site);
            mx += p.getX();
            mz += p.getZ();
            n++;
            ref = mount;
            axis = new BlockPos(0, 0, 1).rotate(mount.rotation(site));
        }
        if (ref == null) return null;
        boolean behind = kind == Kind.BEHIND_FOOT;
        int d = behind ? 120 : 185;
        double sx = mx / n + axis.getX() * (behind ? -d : d), sz = mz / n + axis.getZ() * (behind ? -d : d);
        Vec3 heading = new Vec3(-axis.getX() * (behind ? -1 : 1), 0, -axis.getZ() * (behind ? -1 : 1));
        float yaw = (float) Math.toDegrees(Math.atan2(-heading.x, heading.z));
        int lateral = 0;
        List<Integer> cached = LANES.get(real.id());
        if (cached != null && kind != Kind.BEHIND_FOOT) {
            int idx = 0;
            if (!real.coast()) idx = (LANE_USE.merge(real.id(), 1, Integer::sum) - 1) % cached.size();
            lateral = cached.get(idx);
            LOG.info("[naval-defence] {} {} lane index {} of {} -> lateral {}", real.id(), kind, idx, cached, lateral);
            sx += -axis.getZ() * lateral;
            sz += axis.getX() * lateral;
        } else if (kind != Kind.BEHIND_FOOT && kind != Kind.HELI && kind != Kind.CREATIVE_FOOT) {
            // Survey a lane of clear sea along the heading: first lateral offset with no land or shoal between start and gun.
            int px = -axis.getZ(), pz = axis.getX();
            StringBuilder lanes = new StringBuilder();
            int[] offsets = real.coast() ? new int[]{0, 6, -6, 12, -12, 18, -18, 24, -24, 32, -32, 40, -40} : new int[]{0, 4, -4, 8, -8, 12, -12, 16, -16, 20, -20, 24, -24, 28, -28, 32, -32, 36, -36, 40, -40, 44, -44, 48, -48, 56, -56, 64, -64};
            List<Integer> valid = new ArrayList<>();
            boolean found = false;
            for (int o : offsets) {
                int blocked = 0, firstBlock = -1, lastTop = Integer.MIN_VALUE;
                for (int dd = real.coast() ? 12 : 100; dd <= d; dd += real.coast() ? 3 : 1) {
                    int bx = (int) Math.floor(mx / n + axis.getX() * dd + px * o), bz = (int) Math.floor(mz / n + axis.getZ() * dd + pz * o);
                    level.getChunk(bx >> 4, bz >> 4);
                    int topY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz);
                    int floor = level.getHeight(Heightmap.Types.OCEAN_FLOOR, bx, bz);
                    boolean water = level.getFluidState(new BlockPos(bx, topY - 1, bz)).is(net.minecraft.tags.FluidTags.WATER);
                    var below = level.getBlockState(new BlockPos(bx, topY - 1, bz));
                    boolean firm = below.isSolid() && !below.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW)
                            && !below.is(net.minecraft.tags.BlockTags.LEAVES) && !below.is(net.minecraft.tags.BlockTags.ICE);
                    boolean ok = real.coast() ? water && topY - floor >= 3 : firm && !water && topY - floor <= 1
                            && (lastTop == Integer.MIN_VALUE || Math.abs(topY - lastTop) <= 1)
                            && level.getBlockState(new BlockPos(bx, topY + 1, bz)).getCollisionShape(level, new BlockPos(bx, topY + 1, bz)).isEmpty();
                    lastTop = topY;
                    if (!ok) { if (blocked == 0) firstBlock = dd; blocked++; }
                }
                lanes.append(o).append(':').append(blocked).append(blocked > 0 ? "@d" + firstBlock : "").append(' ');
                if (blocked == 0) {
                    // Every Mk42 must also see the start point from its own muzzle (a lane the bunker or tower hides is rejected).
                    boolean seen = true;
                    double tx = mx / n + axis.getX() * d + px * o, tz = mz / n + axis.getZ() * d + pz * o;
                    int ty = level.getHeight(Heightmap.Types.MOTION_BLOCKING, (int) Math.floor(tx), (int) Math.floor(tz));
                    for (var m : OutpostDefences.mounts(site)) {
                        if (m.kind() != OutpostDefences.Kind.MK42) continue;
                        Vec3 from = Vec3.atCenterOf(m.pos(site)).add(0, 1.5, 0);
                        var hit = level.clip(new net.minecraft.world.level.ClipContext(from, new Vec3(tx, ty + 1.0, tz),
                                net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE,
                                net.minecraft.world.entity.EntityType.ARMOR_STAND.create(level, EntitySpawnReason.COMMAND)));
                        if (hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS) { seen = false; lanes.append("(los blocked ").append(m.key()).append(") "); }
                    }
                    if (seen || real.coast()) { valid.add(o); if (!found) { lateral = o; found = true; } }
                }
            }
            LOG.info("[naval-defence] {} lane survey (lateral:blockedSamples) {} -> lateral {} found={}", real.id(), lanes, lateral, found);
            if (!found) return null;
            // Prefer well separated lanes for the land trials (each one crossed once).
            List<Integer> spaced = new ArrayList<>();
            for (int o : valid) if (spaced.stream().allMatch(q -> Math.abs(q - o) >= 8) || real.coast()) spaced.add(o);
            LOG.info("[naval-defence] {} valid lanes {} spaced {}", real.id(), valid, spaced);
            lateral = spaced.getFirst();
            sx += 0;
            LANES.put(real.id(), spaced);
            LANE_USE.put(real.id(), 1);
            sx += px * lateral;
            sz += pz * lateral;
        }
        BlockPos start = new BlockPos((int) Math.floor(sx), 63, (int) Math.floor(sz));
        int max = switch (kind) {
            case BOAT, LAV, HELI, FOOT -> 2600;
            default -> 400;
        };
        Set<String> keys = new HashSet<>(List.of(real.keys()));
        return new Spec(real, kind, phase, start, heading, yaw, max, keys, null);
    }

    private static boolean begin(ServerLevel level, Spec spec) {
        check(!level.players().isEmpty(), "no player (died earlier?)");
        check(level.getGameRules().get(net.minecraft.world.level.gamerules.GameRules.SPAWN_MOBS) && level.getDifficulty() == net.minecraft.world.Difficulty.HARD,
                "spawn_mobs must be true on Hard");
        var player = level.players().getFirst();
        var site = OutpostSites.get(level).all.get(spec.real.origin());
        int x = spec.start.getX(), z = spec.start.getZ();
        level.getChunk(x >> 4, z >> 4);
        int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        double y = spec.kind == Kind.BOAT || spec.kind == Kind.EMPTY_BOAT || spec.kind == Kind.CREATIVE_BOAT || spec.kind == Kind.STILL_BOAT ? 63.0 : top;
        ttv.migami.jeg.gametest.ShellHitProbe.HITS.clear();
        ttv.migami.jeg.gametest.ShellHitProbe.active = true;
        active = new Trial(level, player, spec, site);
        player.setHealth(20F);
        player.getFoodData().setFoodLevel(20);
        Entity ride = null;
        switch (spec.kind) {
            case BOAT, EMPTY_BOAT, CREATIVE_BOAT, STILL_BOAT -> {
                ride = EntityType.OAK_BOAT.create(level, EntitySpawnReason.COMMAND);
                ride.snapTo(x + 0.5, y, z + 0.5, spec.yaw, 0);
            }
            case LAV -> {
                var lav = ModEntities.LAV150.get().create(level, EntitySpawnReason.COMMAND);
                lav.snapTo(x + 0.5, y, z + 0.5, spec.yaw, 0);
                lav.addEnergy(lav.maxVehicleEnergy());
                ride = lav;
            }
            case HELI -> {
                var heli = ModEntities.AH6.get().create(level, EntitySpawnReason.COMMAND);
                heli.snapTo(x + 0.5, y + 24, z + 0.5, spec.yaw, 0);
                heli.setNoGravity(true);
                ride = heli;
            }
            default -> { }
        }
        active.ride = ride;
        if (ride != null) level.addFreshEntity(ride);
        boolean survival = spec.kind == Kind.STILL_BOAT || spec.kind == Kind.BOAT || spec.kind == Kind.LAV || spec.kind == Kind.HELI || spec.kind == Kind.FOOT || spec.kind == Kind.BEHIND_FOOT;
        if (spec.kind == Kind.EMPTY_BOAT) {
            player.teleportTo(spec.start.getX() + 0.5, 90, spec.start.getZ() + 0.5);
        } else if (ride != null) {
            player.teleportTo(ride.getX(), ride.getY() + 1, ride.getZ());
            check(player.startRiding(ride, true, true), "mount " + spec.kind);
        } else {
            player.teleportTo(x + 0.5, y, z + 0.5);
            player.setYRot(spec.yaw);
        }
        if (spec.kind == Kind.LAV || spec.kind == Kind.FOOT || spec.kind == Kind.BEHIND_FOOT || spec.kind == Kind.CREATIVE_FOOT) {
            if (ride instanceof VehicleEntity v) v.positionRider(player, Entity::setPos);
            Entity root = player.getRootVehicle();
            var box = root.getBoundingBox();
            var body = player.getBoundingBox();
            var head = new net.minecraft.world.phys.AABB(body.minX, player.getEyeY() - .25, body.minZ,
                    body.maxX, body.maxY, body.maxZ);
            boolean clear = level.noBlockCollision(root, box) && level.noBlockCollision(player, head);
            LOG.info("[naval-defence] {} {} {} pre-exposure {} box={} head={} clear={}",
                    spec.real.id(), spec.kind, spec.phase + (spec.focus == null ? "" : " " + spec.focus), spec.start, box, head, clear);
            if (!clear) {
                active = null;
                ttv.migami.jeg.gametest.ShellHitProbe.active = false;
                player.stopRiding();
                if (ride != null) ride.discard();
                return false;
            }
        }
        player.setGameMode(survival ? GameType.SURVIVAL : GameType.CREATIVE);
        if (ride instanceof VehicleEntity) { /* player drives with the real controls */ }
        active.pre(site);
        return true;
    }

    private static void finish(ServerLevel level, boolean fires) {
        Trial t = active;
        active = null;
        ttv.migami.jeg.gametest.ShellHitProbe.active = false;
        t.player.setGameMode(GameType.CREATIVE);
        for (var g : t.guns.values()) if (g.gun != null) g.gun.outpostCrewCease();
        t.report();
        if (t.ride != null && !(t.ride instanceof net.minecraft.world.entity.player.Player)) {
            t.player.stopRiding();
            t.ride.discard();
        }
        if (retriesLeft && fires && (t.stopReason.startsWith("STALLED") || t.stopReason.startsWith("NO MOVEMENT"))
                && t.shells.isEmpty() && t.guns.values().stream().allMatch(g -> g.firstTarget < 0 && g.minRange > OutpostDefences.MK42_RANGE)) {
            stalledRetry = true;
            return;
        }
        t.verify(fires);
    }

    // ------------------------------------------------------------------ observation

    private static final class Gun {
        Mk42Entity gun;
        Pillager crew;
        int firstSeated = -1, firstTarget = -1, shells, hitShells, hullShells, hullCandidates, redirectConfirmed, blockedHull, ownedMismatch;
        double minRange = 1e9, maxRange;
    }

    private static final class Rec {
        String key;
        int tick;
        Vec3 first, last;
        float scale;
        String warhead;
        double range;
        boolean owned, nearGun, inArc, outward;
        boolean gone;
        float arcOff;
        double closest = 1e9;
        float riderHp, applied;
        boolean hull, redirected;
        int attempts, appliedEvents;
    }

    private static final class Trial {
        final ServerLevel level;
        final ServerPlayer player;
        final Spec spec;
        final OutpostSites.Site site;
        Entity ride;
        final Map<String, Gun> guns = new LinkedHashMap<>();
        final Map<UUID, Rec> shells = new LinkedHashMap<>();
        final List<String> events = new ArrayList<>();
        int age, hitTick = -1, firstStaffed = -1, firstShot = -1;
        String stopReason = "";
        float riderLoss;
        final Map<UUID, Float> loss = new HashMap<>();
        float prevRideLoss;
        boolean boatNoted;
        int ambiguousHull;
        boolean rideLost, playerDied;
        float rideHealth0 = Float.NaN, rideLoss;
        boolean preStaffed;
        Vec3 startPos = Vec3.ZERO, checkPos = Vec3.ZERO;
        int probeCursor;
        float unattributed, applied;
        int attempts, pendingAge;
        UUID pendingShell;
        double firstShotTravel = -1;
        int preAssets;
        final Set<BlockPos> wall = new HashSet<>();
        int eligibleSamples, ineligibleSamples;
        String ineligible = "";
        int blockedTicks, openedAt = -1;
        String pre = "";

        Trial(ServerLevel level, ServerPlayer player, Spec spec, OutpostSites.Site site) {
            this.level = level;
            this.player = player;
            this.spec = spec;
            this.site = site;
            for (String k : spec.keys) guns.put(k, new Gun());
        }

        void pre(OutpostSites.Site site) {
            if (spec.kind == Kind.BOAT && spec.phase.equals("reload-wall")) {
                var focusMount = OutpostDefences.mounts(site).stream().filter(m -> m.key().equals(spec.focus)).findFirst().orElseThrow();
                BlockPos gun = focusMount.pos(site);
                for (int i = -30; i <= 30; i++) for (int y = 63; y <= gun.getY() + 12; y++) {
                    BlockPos p = new BlockPos(gun.getX() - (int) (52 * spec.heading.x + i * spec.heading.z),
                            y, gun.getZ() - (int) (52 * spec.heading.z - i * spec.heading.x));
                    if (level.isEmptyBlock(p) && level.setBlock(p, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 2))
                        wall.add(p);
                }
                check(!wall.isEmpty(), "no coastal LOS wall");
            }
            preStaffed = site.staffed;
            startPos = targetRoot().position();
            preAssets = site.assets.size();
            Vec3 at = player.position();
            StringBuilder sb = new StringBuilder();
            for (var mount : OutpostDefences.mounts(site)) {
                if (mount.kind() == OutpostDefences.Kind.MK42) {
                    sb.append(mount.key()).append('@').append(mount.pos(site)).append(" dist=")
                            .append(String.format("%.1f", Math.sqrt(mount.pos(site).distToCenterSqr(at)))).append(' ');
                }
            }
            pre = sb + "centerDist=" + String.format("%.1f", Math.sqrt(site.center.distToCenterSqr(at)))
                    + " loadedChunks=" + level.getChunkSource().getLoadedChunksCount() + " staffed=" + preStaffed
                    + " assets=" + preAssets + " player=" + player.blockPosition() + " ride=" + ride;
            LOG.info("[naval-defence] {} {} {} START {}", spec.real.id(), spec.kind, spec.phase + (spec.focus == null ? "" : " " + spec.focus), pre);
        }

        Entity targetRoot() {
            return player.getRootVehicle();
        }

        void tick() {
            age++;
            if (age % 100 == 0) {
                StringBuilder d = new StringBuilder();
                for (var mount : OutpostDefences.mounts(site)) if (mount.kind() == OutpostDefences.Kind.MK42)
                    d.append(mount.key()).append('=').append(String.format("%.1f", Math.sqrt(mount.pos(site).distToCenterSqr(targetRoot().position())))).append(' ');
                LOG.info("[naval-defence] {} {} {} t{} pos={} ride={} gunDist {}centerDist={} staffed={} assets={} chunks={} hp={}", spec.real.id(), spec.kind,
                        spec.phase, age, targetRoot().position(), ride == null ? null : ride.getType(), d,
                        String.format("%.1f", Math.sqrt(site.center.distToCenterSqr(targetRoot().position()))), site.staffed,
                        site.assets.size(), level.getChunkSource().getLoadedChunksCount(), player.getHealth());
            }
            if (age % 100 == 50 && spec.kind != Kind.EMPTY_BOAT) {
                for (var e : guns.entrySet()) {
                    Gun g = e.getValue();
                    if (g.gun == null || read(TARGET, g.gun) != null) continue;
                    var mount = OutpostDefences.mounts(site).stream().filter(m -> m.key().equals(e.getKey())).findFirst().orElseThrow();
                    Entity root = targetRoot();
                    Vec3 eye = g.gun.muzzle(1.0F), at = root.getBoundingBox().getCenter();
                    var hit = level.clip(new net.minecraft.world.level.ClipContext(eye, at, net.minecraft.world.level.ClipContext.Block.COLLIDER,
                            net.minecraft.world.level.ClipContext.Fluid.NONE, g.gun));
                    LOG.info("[naval-defence] DIAG {} {} t{} no target: hostile={} dist={} arc={} loadedBetween={} elevNaN={} clip={} at {} feetBlock={} below={} yard={}",
                            spec.real.id(), e.getKey(), age, OutpostVehicles.hostile(g.gun, player), String.format("%.1f", g.gun.distanceTo(root)),
                            OutpostDefences.arc(g.gun, mount, at), OutpostVehicles.loadedBetween(level, g.gun.blockPosition(), root.blockPosition()),
                            Double.isNaN(Mk42Entity.elevationFor(Mk42Entity.BALLISTICS, Math.hypot(at.x - eye.x, at.z - eye.z), at.y - eye.y)),
                            hit.getType() + " loc=" + hit.getLocation() + " state=" + level.getBlockState(hit.getBlockPos()) + " player=" + player.position(), hit.getBlockPos(), level.getBlockState(player.blockPosition()).getBlock(),
                            level.getBlockState(player.blockPosition().below()).getBlock(), site.bounds().inflate(12).contains(at));
                }
            }
            if (!player.isAlive()) { playerDied = true; stopReason = "player died"; }
            boolean mounted = spec.kind != Kind.BOAT && spec.kind != Kind.LAV && spec.kind != Kind.HELI || player.getVehicle() == ride;
            if (!mounted && !rideLost) {
                rideLost = true;
                events.add("t" + age + " rider left ride, ride removed=" + (ride == null || ride.isRemoved()));
            }
            if (ride instanceof VehicleEntity v) {
                if (Float.isNaN(rideHealth0)) rideHealth0 = v.vehicleHealth();
                rideLoss = rideHealth0 - v.vehicleHealth();
            }
            if (site.staffed && firstStaffed < 0) firstStaffed = age;
            for (var e : guns.entrySet()) {
                Gun g = e.getValue();
                UUID id = site.assets.get(e.getKey());
                if (id != null && level.getEntity(id) instanceof Mk42Entity m) {
                    g.gun = m;
                    g.crew = m.getControllingPassenger() instanceof Pillager p ? p : null;
                    if (g.crew != null && g.firstSeated < 0) {
                        g.firstSeated = age;
                        events.add("t" + age + " " + e.getKey() + " seated gunner " + g.crew.getUUID() + " entityTicking="
                                + level.isPositionEntityTicking(m.blockPosition()));
                    }
                    Object tgt = read(TARGET, m);
                    if (tgt != null && g.firstTarget < 0) {
                        g.firstTarget = age;
                        events.add("t" + age + " " + e.getKey() + " target " + tgt + " range=" + String.format("%.1f", m.distanceTo((Entity) tgt)));
                    }
                    if (spec.kind != Kind.EMPTY_BOAT) {
                        double r = m.distanceTo(targetRoot());
                        g.minRange = Math.min(g.minRange, r);
                        g.maxRange = Math.max(g.maxRange, r);
                    }
                }
            }
            // Silence only means something while the boat stays a geometrically valid target for the focus gun.
            boolean control = spec.kind == Kind.EMPTY_BOAT || spec.kind == Kind.CREATIVE_BOAT;
            if (control && spec.focus != null && age >= 40 && age % 10 == 0 && ride != null) {
                Gun g = guns.get(spec.focus);
                var mount = OutpostDefences.mounts(site).stream().filter(m -> m.key().equals(spec.focus)).findFirst().orElseThrow();
                String why = "gun or crew missing";
                if (g.gun != null && g.crew != null && g.crew.isAlive()) {
                    Vec3 at = ride.getBoundingBox().getCenter();
                    double dist = g.gun.distanceTo(ride);
                    var hit = level.clip(new net.minecraft.world.level.ClipContext(g.gun.muzzle(1F), at,
                            net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, g.gun));
                    boolean wet = !level.getFluidState(BlockPos.containing(ride.getX(), 62, ride.getZ())).isEmpty();
                    boolean ok = dist > 14 && dist < OutpostDefences.MK42_RANGE && OutpostDefences.arc(g.gun, mount, at)
                            && OutpostVehicles.loadedBetween(level, g.gun.blockPosition(), ride.blockPosition())
                            && hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS && wet && !ride.isRemoved();
                    why = ok ? null : "dist=" + dist + " arc=" + OutpostDefences.arc(g.gun, mount, at) + " clip=" + hit.getType() + " water=" + wet;
                }
                if (why == null) eligibleSamples++;
                else if (ineligibleSamples++ == 0) ineligible = "t" + age + " " + why;
            }
            if (!wall.isEmpty()) {
                Gun g = guns.get(spec.focus);
                if (g.crew != null && g.gun.distanceTo(targetRoot()) <= 155 && level.isPositionEntityTicking(g.gun.blockPosition())
                        && OutpostVehicles.loadedBetween(level, g.gun.blockPosition(), targetRoot().blockPosition())) {
                    var hit = level.clip(new net.minecraft.world.level.ClipContext(g.gun.muzzle(1F), targetRoot().getBoundingBox().getCenter(),
                            net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, g.gun));
                    if (hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK && wall.contains(hit.getBlockPos()) && ++blockedTicks == 60) {
                        openedAt = age;
                        for (BlockPos p : wall) level.setBlock(p, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2);
                        wall.clear();
                        LOG.info("[naval-defence] {} generated coastal wall removed t{} after {} blocked ticks range={} firstOrder={}",
                                spec.real.id(), age, blockedTicks, g.gun.distanceTo(targetRoot()), g.firstTarget);
                    }
                }
            }
            for (Entity en : level.getAllEntities()) {
                if (!(en instanceof ShellEntity sh)) continue;
                Rec r = shells.get(sh.getUUID());
                if (r == null) {
                    int launcher = (int) read(LAUNCHER, sh);
                    String key = null;
                    Gun gun = null;
                    for (var e : guns.entrySet()) if (e.getValue().gun != null && e.getValue().gun.getId() == launcher) {
                        key = e.getKey();
                        gun = e.getValue();
                    }
                    if (key == null) continue;
                    r = new Rec();
                    r.key = key;
                    r.tick = age;
                    r.first = sh.position();
                    r.scale = (float) read(SCALE, sh);
                    r.warhead = sh.warhead() == Mk42Entity.HE ? "HE" : sh.warhead() == Mk42Entity.AP ? "AP" : "other";
                    int owner = (int) read(OWNER, sh);
                    r.owned = gun.crew != null && owner == gun.crew.getId()
                            && gun.crew.entityTags().contains("jeg_outpost_gun:" + gun.gun.getUUID());
                    r.nearGun = sh.position().distanceTo(gun.gun.position().add(0, 1.5, 0)) < 8;
                    Vec3 v = sh.getDeltaMovement();
                    Vec3 facing = Vec3.directionFromRotation(0, gun.gun.getYRot());
                    r.outward = v.x * facing.x + v.z * facing.z > 0;
                    r.range = gun.gun.distanceTo(targetRoot());
                    float bearing = (float) -Math.toDegrees(Math.atan2(v.x, v.z));
                    // Against the mount's fixed facing and its own half arc (+2 deg ballistic slack), not the turned gun.
                    String mk = key;
                    var mount = OutpostDefences.mounts(site).stream().filter(m -> m.key().equals(mk)).findFirst().orElseThrow();
                    r.arcOff = net.minecraft.util.Mth.wrapDegrees(facing(site, mount) - bearing);
                    r.inArc = Math.abs(r.arcOff) <= mount.arc() + 2;
                    shells.put(sh.getUUID(), r);
                    gun.shells++;
                    if (firstShot < 0) { firstShot = age; firstShotTravel = targetRoot().position().distanceTo(startPos); }
                    events.add("t" + age + " " + key + " SHELL " + sh.getUUID() + " " + r.warhead + " scale=" + r.scale
                            + " owned=" + r.owned + " nearGun=" + r.nearGun + " inArc=" + r.inArc + " arcOff=" + String.format("%.1f", r.arcOff) + " outward=" + r.outward
                            + " range=" + String.format("%.1f", r.range));
                }
                r.last = sh.position();
                r.closest = Math.min(r.closest, sh.position().distanceTo(targetRoot().getBoundingBox().getCenter()));
            }
            while (probeCursor < ttv.migami.jeg.gametest.ShellHitProbe.HITS.size()) {
                var h = ttv.migami.jeg.gametest.ShellHitProbe.HITS.get(probeCursor++);
                Rec rec = shells.get(h.shell());
                Gun gun = rec == null ? null : guns.get(rec.key);
                boolean ours = rec != null && ride != null && h.victimId() == ride.getId() && gun.gun != null && gun.gun.getId() == h.launcherId()
                        && gun.crew != null && gun.crew.getId() == h.ownerId();
                String line = "victim=" + h.victimType() + "#" + h.victimId() + "/" + h.victim() + " shell=" + h.shell() + " mount="
                        + (rec == null ? "-" : rec.key) + " gun=" + (gun == null || gun.gun == null ? "-" : gun.gun.getUUID())
                        + " launcherId=" + h.launcherId() + " amount=" + h.amount() + " hull " + h.before() + " -> " + h.after()
                        + " returned=" + h.returned() + " removedOrWrecked=" + h.removed();
                if (!ours) {
                    events.add("t" + age + " hull hurt NOT ours/unattributed " + line);
                } else if (h.applied()) {
                    rec.hull = true;
                    gun.hullShells++;
                    if (hitTick < 0) hitTick = age;
                    events.add("t" + age + " HIT hull APPLIED (source-attributed) " + line);
                } else {
                    gun.blockedHull++;
                    events.add("t" + age + " hull attempt BLOCKED/no loss " + line);
                }
            }
            List<UUID> removedNow = new ArrayList<>();
            for (var e : shells.entrySet()) {
                Rec r = e.getValue();
                if (r.gone) continue;
                Entity sh = level.getEntity(e.getKey());
                if (sh == null || sh.isRemoved()) {
                    r.gone = true;
                    removedNow.add(e.getKey());
                    if (r.last != null) {
                        double near = Math.sqrt(targetRoot().getBoundingBox().distanceToSqr(r.last));
                        r.closest = Math.min(r.closest, near);
                    }
                }
            }
            float dHull = rideLoss - prevRideLoss;
            prevRideLoss = rideLoss;
            if (pendingShell != null && age - pendingAge <= 1 && dHull > 0.5F && hpBefore >= 0 && player.getHealth() >= hpBefore) {
                Rec rec = shells.get(pendingShell);
                rec.redirected = true;
                guns.get(rec.key).redirectConfirmed++;
                events.add("t" + age + " DIAGNOSTIC redirect inference (not a hit): rider damage event names shell " + pendingShell + " from " + rec.key
                        + ", hull -" + dHull + " the same tick, rider health unchanged " + player.getHealth());
                pendingShell = null;
            }
            if (pendingShell != null && age - pendingAge > 1) pendingShell = null;
            boolean boatGone = spec.kind == Kind.BOAT && ride != null && ride.isRemoved() && !boatNoted;
            if (boatGone) boatNoted = true;
            if (dHull > 0.5F || boatGone) {
                // Hull credit only when exactly one tracked Mk42 shell ended this tick and ended at the hull.
                List<UUID> cand = new ArrayList<>();
                for (UUID id : removedNow) if (shells.get(id).closest < 6) cand.add(id);
                Rec only = cand.size() == 1 ? shells.get(cand.get(0)) : null;
                if (only != null) {
                    only.hull = true;
                    guns.get(only.key).hullCandidates++;
                    events.add("t" + age + " DIAGNOSTIC hull change (" + (boatGone ? "boat destroyed" : "hp -" + dHull) + ") sole shell ending at hull "
                            + cand.get(0) + " from " + only.key + " closest=" + String.format("%.2f", only.closest) + " (NOT credited as a hit)");
                } else {
                    events.add("t" + age + " hull change " + dHull + " boatGone=" + boatGone + " NOT credited (ended shells="
                            + removedNow.size() + " candidates=" + cand.size() + ")");
                    ambiguousHull++;
                }
            }
        }

        float hpBefore = -1;
        void after(DamageSource source, float base, float taken, boolean blocked) {
            Entity direct = source.getDirectEntity();
            Rec rec = direct instanceof ShellEntity sh ? shells.get(sh.getUUID()) : null;
            float hpNow = player.getHealth();
            events.add("t" + age + " AFTER_DAMAGE base=" + base + " taken=" + taken + " blocked=" + blocked + " healthBefore=" + hpBefore
                    + " healthAfter=" + hpNow + " applied=" + (hpBefore - hpNow) + " shell=" + (rec != null)
                    + " impactRangeGun=" + (rec == null ? "-" : String.format("%.1f", guns.get(rec.key).gun.distanceTo(player))));
            if (rec != null && hpBefore - hpNow > 0) {
                rec.applied += hpBefore - hpNow;
                applied += hpBefore - hpNow;
                rec.riderHp += taken;
                loss.merge(direct.getUUID(), hpBefore - hpNow, Float::sum);
                if (rec.appliedEvents++ == 0) guns.get(rec.key).hitShells++;
                if (hitTick < 0) hitTick = age;
                events.add("t" + age + " HIT rider APPLIED " + (hpBefore - hpNow) + " HP via shell " + direct.getUUID() + " from " + rec.key);
            }
        }

        void damage(DamageSource source, float amount) {
            hpBefore = player.getHealth();
            Entity direct = source.getDirectEntity();
            Entity attacker = source.getEntity();
            UUID shell = direct instanceof ShellEntity s ? s.getUUID() : null;
            Rec rec = shell == null ? null : shells.get(shell);
            boolean byGunner = false;
            for (Gun g : guns.values()) if (g.crew != null && attacker == g.crew) byGunner = true;
            events.add("t" + age + " player damage " + amount + " type=" + source.getMsgId() + " direct=" + direct
                    + " attacker=" + attacker + " shell=" + shell + " tracked=" + (rec != null) + " byGunner=" + byGunner
                    + " hp=" + player.getHealth());
            // ALLOW_DAMAGE is only an attempt. Applied loss is credited from AFTER_DAMAGE (after()), except a rider the
            // vehicle protects: the hit is then credited as redirected into the hull (no health change expected).
            if (rec != null) {
                rec.attempts++;
                attempts++;
                pendingShell = shell;
                pendingAge = age;
            } else {
                unattributed += amount;
            }
        }

        boolean done() {
            if (spec.kind == Kind.STILL_BOAT) {
                if (hitTick >= 0 && age - hitTick >= 10 && guns.get(spec.focus).shells > 0) { stopReason = "hit"; return true; }
                if (playerDied) return true;
            }
            if ((spec.kind == Kind.LAV || spec.kind == Kind.FOOT) && shells.isEmpty() && player.getHealth() <= 12F && player.isAlive()) {
                stopReason = "STALLED: rider losing health to terrain with no shell fired (hp=" + player.getHealth() + ") at " + targetRoot().position();
                return true;
            }
            if (spec.kind == Kind.BOAT || spec.kind == Kind.FOOT || spec.kind == Kind.LAV || spec.kind == Kind.HELI) {
                boolean allFired = spec.focus != null ? guns.get(spec.focus).shells > 0 : guns.values().stream().allMatch(g -> g.shells > 0);
                if (hitTick >= 0 && age - hitTick >= 30 && (allFired || age - hitTick >= 400)) { stopReason = "hit" + (allFired ? "" : " (not every mount fired)"); return true; }
                if (hitTick >= 0 && player.getHealth() <= 8F && age - hitTick >= 10) { stopReason = "rider low health, stopped"; return true; }
                if (playerDied) return true;
                double r = guns.values().stream().filter(g -> g.gun != null).mapToDouble(g -> g.gun.distanceTo(targetRoot())).min().orElse(999);
                if (age >= 900 && firstStaffed < 0 && Math.sqrt(site.center.distToCenterSqr(targetRoot().position())) < 100) {
                    stopReason = "NOT STAFFED within 100 of camp centre: homes=" + site.homes.size() + " assets=" + site.assets.keySet()
                            + " mobs=" + level.getGameRules().get(net.minecraft.world.level.gamerules.GameRules.SPAWN_MOBS);
                    return true;
                }
                if (age % 200 == 0 && spec.kind != Kind.HELI) {
                    if (age >= 400 && targetRoot().position().distanceTo(checkPos) < 2.0) {
                        stopReason = "STALLED: moved " + String.format("%.1f", targetRoot().position().distanceTo(checkPos)) + " blocks in 200 ticks at " + targetRoot().position();
                        return true;
                    }
                    checkPos = targetRoot().position();
                }
                if (age >= 300 && targetRoot().position().distanceTo(startPos) < 10) {
                    stopReason = "NO MOVEMENT from start (client input not driving ride)";
                    return true;
                }
                if (age > 200 && r < 18) { stopReason = "reached min range"; return true; }
            }
            return age >= spec.maxTicks;
        }

        void report() {
            for (String e : events) LOG.info("[naval-defence] {} {} {} {}", spec.real.id(), spec.kind, spec.phase + (spec.focus == null ? "" : " " + spec.focus), e);
            for (var g : guns.entrySet()) {
                Gun v = g.getValue();
                LOG.info("[naval-defence] {} {} {} MOUNT {} gun={} gunner={} seatedAt={} targetAt={} shells={} riderHitEvents={} hullHitShells={} blockedHull={} range {}..{} stop={}",
                        spec.real.id(), spec.kind, spec.phase + (spec.focus == null ? "" : " " + spec.focus), g.getKey(), v.gun == null ? null : v.gun.getUUID(),
                        v.crew == null ? null : v.crew.getUUID(), v.firstSeated, v.firstTarget, v.shells, v.hitShells, v.hullShells, v.blockedHull,
                        String.format("%.1f", v.minRange), String.format("%.1f", v.maxRange), stopReason);
            }
            int rider = 0, hull = 0, miss = 0, open = 0;
            for (Rec r : shells.values()) {
                if (!r.gone) open++;
                else if (r.appliedEvents > 0) rider++;
                else if (r.hull) hull++;
                else miss++;
            }
            LOG.info("[naval-defence] {} {} {} SHELLS total={} rider={} hullOnly={} missOrUncredited={} unresolved={} minClosest={}",
                    spec.real.id(), spec.kind, spec.phase + (spec.focus == null ? "" : " " + spec.focus), shells.size(), rider, hull, miss, open,
                    String.format("%.2f", shells.values().stream().mapToDouble(r -> r.closest).min().orElse(-1)));
            LOG.info("[naval-defence] {} {} {} SUMMARY ticks={} staffedAt={} firstShotAt={} preStaffed={} preAssets={} riderHpLossTotal={} appliedHp={} firstShotTravel={} "
                            + "perShellLoss={} rideHullLoss={} ambiguousHull={} unattributedPlayerDmg={} hitTick={} rideLost={} playerDied={} loadedChunksNow={} scales={}",
                    spec.real.id(), spec.kind, spec.phase + (spec.focus == null ? "" : " " + spec.focus), age, firstStaffed, firstShot, preStaffed, preAssets, riderLoss, applied, String.format("%.1f", firstShotTravel), loss,
                    rideLoss, ambiguousHull, unattributed, hitTick, rideLost, playerDied, level.getChunkSource().getLoadedChunksCount(),
                    shells.values().stream().map(r -> r.scale).distinct().toList());
        }

        void verify(boolean fires) {
            String tag = spec.tag();
            int total = shells.size();
            if (spec.kind == Kind.BOAT && spec.phase.equals("reload-wall")) {
                int ordered = guns.get(spec.focus).firstTarget;
                if (openedAt < 0 || ordered <= openedAt || firstShot <= openedAt)
                    FAILURES.add(tag + ": wall opened t" + openedAt + " first order t" + ordered + " shot t" + firstShot);
            }
            if (!fires) {
                if (spec.kind == Kind.EMPTY_BOAT || spec.kind == Kind.CREATIVE_BOAT) {
                    LOG.info("[naval-defence] {} control eligibility samples={} ineligible={} {}", tag, eligibleSamples, ineligibleSamples, ineligible);
                    if (eligibleSamples < 30 || ineligibleSamples != 0)
                        FAILURES.add(tag + ": control boat was not a valid target throughout (" + eligibleSamples + "/" + ineligibleSamples + " " + ineligible + ")");
                    for (var g : guns.entrySet()) if (g.getValue().firstTarget >= 0) FAILURES.add(tag + ": control acquired by " + g.getKey());
                }
                for (var g : guns.entrySet()) if (g.getValue().firstSeated < 0) FAILURES.add(tag + ": control without a live seated gunner at " + g.getKey());
                for (var g : guns.entrySet()) if (g.getValue().shells != 0) FAILURES.add(tag + ": control fired from " + g.getKey() + " x" + g.getValue().shells);
                if (total != 0) FAILURES.add(tag + ": control fired " + total + " shells");
                return;
            }
            if (spec.kind == Kind.HELI) {
                LOG.info("[naval-defence] {} aircraft: selection={} shells={} confirmedHit={}", tag,
                        guns.values().stream().anyMatch(g -> g.firstTarget >= 0), total, hitTick >= 0);
                if (guns.values().stream().noneMatch(g -> g.firstTarget >= 0) || total == 0)
                    FAILURES.add(tag + ": aircraft was not acquired or no Mk42 shell was fired (selection/fire required)");
            }
            if (spec.phase.equals("fresh") && (preStaffed || preAssets != 0)) FAILURES.add(tag + ": pre-staffed fixture");
            if (spec.phase.equals("fresh") && firstStaffed < 0) FAILURES.add(tag + ": never staffed by approach");
            if (spec.phase.equals("fresh")) for (var g : guns.entrySet())
                if (g.getValue().firstSeated < 0) FAILURES.add(tag + ": mount " + g.getKey() + " never got a seated gunner on the fresh approach");
            if (spec.focus != null && guns.get(spec.focus).shells == 0)
                FAILURES.add(tag + ": approached mount " + spec.focus + " never fired (" + stopReason + ")");
            if (total == 0) FAILURES.add(tag + ": no shells fired (" + stopReason + ")");
            for (Rec r : shells.values()) {
                if (!r.owned || !r.nearGun || !r.inArc || !r.outward || r.scale != 0.5F)
                    FAILURES.add(tag + ": shell trace failed " + r.key + " owned=" + r.owned + " nearGun=" + r.nearGun
                            + " arc=" + r.inArc + " arcOff=" + r.arcOff + " scale=" + r.scale);
            }
            for (var g : guns.entrySet()) {
                if (g.getValue().shells > 0) FIRED.add(spec.real.id() + " " + g.getKey());
                if (g.getValue().shells == 0 && spec.focus == null && spec.kind != Kind.HELI && spec.phase.equals("fresh")) FAILURES.add(tag + ": mount " + g.getKey() + " never fired");
                if (g.getValue().hitShells + g.getValue().hullShells > 0) MOUNT_HITS.merge(spec.real.id() + " " + g.getKey() + " " + spec.kind, 1, Integer::sum);
            }
            if (hitTick >= 0) HITS.merge(spec.kind.name(), 1, Integer::sum);
            if ((spec.kind == Kind.BOAT || spec.kind == Kind.FOOT || spec.kind == Kind.LAV || spec.kind == Kind.HELI) && firstShot >= 0 && firstShotTravel < 15)
                FAILURES.add(tag + ": first shot before inbound travel (" + firstShotTravel + ")");
            for (Rec r : shells.values()) if (r.applied > 6.001F)
                FAILURES.add(tag + ": applied HP loss " + r.applied + " outside (0,6]");
            for (var e : loss.entrySet()) {
                if (e.getValue() > 6.0F) FAILURES.add(tag + ": single shell cost player " + e.getValue() + " HP");
            }
        }
    }

    // ------------------------------------------------------------------ synthetic fixture (staged templates, flat world)

    private static Mk42Entity synGun;
    private static Pillager synCrew;
    private static Entity synBoat;
    private static Entity synVillager;
    private static OutpostSites.Site synSite;
    private static final BlockPos SYN_BATTERY = new BlockPos(0, -61, 60);

    private void synthetic(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty hard");
            server.runCommand("gamerule spawn_mobs true");
            server.runCommand("gamerule advance_time false");
            server.runCommand("time set noon");
            server.runCommand("forceload add -16 -16 63 200");
            server.runCommand("tp @a 24 -60 90");
            context.waitTicks(40);
            server.runOnServer(s -> synStage(s.overworld()));
            for (int i = 0; i < 600 && !server.computeOnServer(s -> synCrewUp(s.overworld())); i++) context.waitTick();
            server.runOnServer(s -> check(synCrew != null && synGun.outpostOwned(), "synthetic gun has no crew"));
            LOG.info("[naval-defence] SYNTHETIC fixture gun={} gunner={} at {}", synGun.getUUID(), synCrew.getUUID(), synGun.position());

            // D: a villager shares the boat with the player: ineligible, silence.
            server.runOnServer(s -> synTarget(s.overworld(), true));
            int d0 = server.computeOnServer(s -> synGun.outpostCrewShots());
            context.waitTicks(100);
            server.runOnServer(s -> synMounted(s.overworld(), 2, "mixed boat t100"));
            context.waitTicks(100);
            server.runOnServer(s -> synMounted(s.overworld(), 2, "mixed boat t200"));
            int d1 = server.computeOnServer(s -> synGun.outpostCrewShots());
            server.runOnServer(s -> {
                var pl = s.overworld().players();
                var pv = pl.isEmpty() ? null : pl.getFirst().getVehicle();
                LOG.info("[naval-defence] SYNTHETIC mixed occupants state: players={} hp={} vehicle={} passengers={} target={} villagers={}",
                        pl.size(), pl.isEmpty() ? "-" : pl.getFirst().getHealth(), pv, pv == null ? null : pv.getPassengers(),
                        read(TARGET, synGun), pv == null ? 0 : pv.getPassengers().stream().filter(e -> e.getType() == EntityType.VILLAGER).count());
            });
            LOG.info("[naval-defence] SYNTHETIC mixed occupants (player + villager): shots {} -> {}", d0, d1);
            synFail(d1 != d0, "mixed boat occupants were engaged");
            server.runOnServer(s -> synClear(s.overworld()));

            // A: wall between gun and a Survival boat rider: silence while blocked, fire once the wall is removed.
            server.runOnServer(s -> synTarget(s.overworld(), false));
            server.runOnServer(s -> synWall(s.overworld(), true));
            int a0 = server.computeOnServer(s -> synGun.outpostCrewShots());
            context.waitTicks(200);
            int a1 = server.computeOnServer(s -> synGun.outpostCrewShots());
            LOG.info("[naval-defence] SYNTHETIC obstacle: shots {} -> {} with wall, gunnerSeated={}", a0, a1,
                    server.computeOnServer(s -> synGun.getControllingPassenger() == synCrew));
            synFail(a1 != a0, "obstacle: gun fired through the wall");
            server.runOnServer(s -> synWall(s.overworld(), false));
            for (int i = 0; i < 300 && server.computeOnServer(s -> synGun.outpostCrewShots()) == a1; i += 5) context.waitTicks(5);
            int a2 = server.computeOnServer(s -> synGun.outpostCrewShots());
            LOG.info("[naval-defence] SYNTHETIC obstacle removed: shots {} -> {}", a1, a2);
            synFail(a2 == a1, "obstacle: no fire after wall removed");
            server.runOnServer(s -> synClear(s.overworld()));
            context.waitTicks(100);

            // Damage scale: gunner-launched vs player-launched shell with the same HE warhead.
            server.runOnServer(s -> {
                var level = s.overworld();
                var player = level.players().getFirst();
                var vel = new Vec3(0, 0.06, 15);
                var byGunner = new ShellEntity(ModEntities.CANNON_SHELL.get(), level, synCrew, synGun, new Vec3(5, -40, 80), vel, Mk42Entity.BALLISTICS, Mk42Entity.HE);
                var byPlayer = new ShellEntity(ModEntities.CANNON_SHELL.get(), level, player, synGun, new Vec3(5, -40, 80), vel, Mk42Entity.BALLISTICS, Mk42Entity.HE);
                float g = (float) read(SCALE, byGunner), p = (float) read(SCALE, byPlayer);
                LOG.info("[naval-defence] SYNTHETIC damageScale gunner={} player={} (same HE warhead)", g, p);
                check(g == 0.5F && p == 1.0F, "damage scale " + g + "/" + p);
            });

            // B: operator loss. Kill the gunner with a Survival boat target in range: no shells meanwhile.
            server.runOnServer(s -> synTarget(s.overworld(), false));
            int b0 = server.computeOnServer(s -> synGun.outpostCrewShots());
            server.runOnServer(s -> synCrew.kill(s.overworld()));
            context.waitTicks(210);
            int b1 = server.computeOnServer(s -> synGun.outpostCrewShots());
            LOG.info("[naval-defence] SYNTHETIC operator loss: shots {} -> {} (gunner dead, seat={})", b0, b1,
                    server.computeOnServer(s -> String.valueOf(synGun.getControllingPassenger())));
            synFail(b1 - b0 > 1, "gun fired without its operator");
            server.runOnServer(s -> synClear(s.overworld()));

            // C: a human takes the seat of the unmanned gun: stays in control, the crew path does not fire or eject.
            server.runOnServer(s -> {
                var player = s.overworld().players().getFirst();
                new java.util.ArrayList<>(synGun.getPassengers()).forEach(Entity::stopRiding);
                player.setGameMode(GameType.SURVIVAL);
                check(player.startRiding(synGun, true, true), "human could not take the seat");
            });
            int c0 = server.computeOnServer(s -> synGun.outpostCrewShots());
            context.waitTicks(200);
            boolean still = server.computeOnServer(s -> synGun.getControllingPassenger() == s.overworld().players().getFirst());
            int c1 = server.computeOnServer(s -> synGun.outpostCrewShots());
            LOG.info("[naval-defence] SYNTHETIC human control: still controlling={} crewShots {} -> {}", still, c0, c1);
            synFail(!still || c1 != c0, "human seat was taken or the crew fired");
            // Player capture check: the seated human fires a real round with the left mouse button; the spawned shell must
            // be owned by the player and carry scale 1.0 (the AI gunner's shells carry 0.5 above).
            context.runOnClient(mc -> { mc.player.setYRot(0F); mc.player.setXRot(-30F); });
            context.waitTicks(40);
            context.getInput().pressKey(ttv.migami.jeg.client.KeyBindings.RELOAD);
            context.waitTicks(140);
            Set<UUID> before = server.computeOnServer(s -> {
                Set<UUID> ids = new HashSet<>();
                for (Entity e : s.overworld().getAllEntities()) if (e instanceof ShellEntity) ids.add(e.getUUID());
                return ids;
            });
            context.getInput().holdKey(o -> o.keyAttack);
            context.waitTicks(3);
            context.getInput().releaseKey(o -> o.keyAttack);
            String[] fired = null;
            for (int w = 0; w < 40 && fired == null; w++) {
                context.waitTick();
                fired = server.computeOnServer(s -> {
                    var pl = s.overworld().players().getFirst();
                    for (Entity e : s.overworld().getAllEntities()) {
                        if (e instanceof ShellEntity sh && !before.contains(e.getUUID())) {
                            return new String[] {e.getUUID().toString(), String.valueOf(read(SCALE, sh)), String.valueOf(read(OWNER, sh)),
                                    String.valueOf(read(LAUNCHER, sh)), String.valueOf(pl.getId()), String.valueOf(synGun.getId())};
                        }
                    }
                    return null;
                });
            }
            LOG.info("[naval-defence] SYNTHETIC player-fired round (real attack key from the seated human): {} (shell, scale, ownerId, launcherId, playerId, gunId)",
                    fired == null ? "NO SHELL" : String.join(", ", fired));
            synFail(fired == null, "the seated player could not fire a real Mk42 round");
            if (fired != null) {
                synFail(!fired[1].equals("1.0"), "player-fired shell scale " + fired[1] + " (expected 1.0)");
                synFail(!fired[2].equals(fired[4]), "player-fired shell owner " + fired[2] + " is not the player " + fired[4]);
                synFail(!fired[3].equals(fired[5]), "player-fired shell launcher " + fired[3] + " is not the gun " + fired[5]);
            }
            server.runOnServer(s -> s.overworld().players().getFirst().stopRiding());
        }
        LOG.info("[naval-defence] SYNTHETIC complete");
    }

    private static void synMounted(ServerLevel level, int expect, String label) {
        var player = level.players().getFirst();
        var ride = player.getVehicle();
        int n = ride == null ? 0 : ride.getPassengers().size();
        LOG.info("[naval-defence] SYNTHETIC {} passengers={} (expect {}) target={}", label, n, expect, read(TARGET, synGun));
        synFail(n != expect, label + ": passengers " + n);
    }

    private static void synFail(boolean bad, String message) {
        if (bad) FAILURES.add("synthetic: " + message);
    }

    private static void synStage(ServerLevel level) {
        BlockPos origin = new BlockPos(0, -61, 0);
        synPlace(level, "yard_depot", origin);
        synPlace(level, "coast_battery", SYN_BATTERY);
        var profile = new OutpostProfile(2, 1, OutpostRegion.PLAINS, 2, true,
                java.util.Optional.of(new OutpostProfile.Battery(SYN_BATTERY, net.minecraft.world.level.block.Rotation.NONE)));
        synSite = OutpostSites.get(level).register(level, origin, net.minecraft.world.level.block.Rotation.NONE, 2, true, profile);
        synSite.staffed = true;
        synSite.expandedRoster = true;
    }

    private static void synPlace(ServerLevel level, String name, BlockPos origin) {
        var id = ttv.migami.jeg.Reference.id("outpost/v2/regional/" + name);
        var template = level.getStructureManager().get(id).orElseThrow();
        check(template.placeInWorld(level, origin, origin,
                new net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings().setIgnoreEntities(true),
                level.getRandom(), net.minecraft.world.level.block.Block.UPDATE_CLIENTS), "could not stage " + id);
    }

    private static boolean synCrewUp(ServerLevel level) {
        UUID id = synSite.assets.get("mk42_coast");
        if (id == null || !(level.getEntity(id) instanceof Mk42Entity m) || !(m.getControllingPassenger() instanceof Pillager c)) return false;
        synGun = m;
        synCrew = c;
        return true;
    }

    private static void synWall(ServerLevel level, boolean up) {
        var state = up ? net.minecraft.world.level.block.Blocks.STONE.defaultBlockState() : net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        for (int x = -10; x <= 20; x++) for (int y = -61; y <= -30; y++) level.setBlockAndUpdate(new BlockPos(x, y, 100), state);
    }

    private static void synTarget(ServerLevel level, boolean villager) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = 0; x <= 11; x++) for (int z = 113; z <= 172; z++) {
            level.setBlockAndUpdate(pos.set(x, -63, z), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(pos.set(x, -62, z), net.minecraft.world.level.block.Blocks.WATER.defaultBlockState());
            level.setBlockAndUpdate(pos.set(x, -61, z), net.minecraft.world.level.block.Blocks.WATER.defaultBlockState());
        }
        var player = level.players().getFirst();
        player.stopRiding();
        var boat = EntityType.OAK_BOAT.create(level, EntitySpawnReason.COMMAND);
        boat.snapTo(5.5, -60.4, 165.5, 180, 0);
        level.addFreshEntity(boat);
        check(player.startRiding(boat, true, true), "mount synthetic boat");
        synBoat = boat;
        synVillager = null;
        if (villager) {
            var v = EntityType.VILLAGER.create(level, EntitySpawnReason.COMMAND);
            v.setNoAi(true);
            v.snapTo(5.5, -60.4, 165.5);
            level.addFreshEntity(v);
            check(v.startRiding(boat, true, true), "mount villager");
            synVillager = v;
        }
        player.setHealth(20F);
        player.setGameMode(GameType.SURVIVAL);
    }

    private static void synClear(ServerLevel level) {
        var player = level.players().getFirst();
        player.setGameMode(GameType.CREATIVE);
        player.stopRiding();
        if (synVillager != null) {
            synVillager.discard();
            check(synVillager.isRemoved() && level.getEntity(synVillager.getUUID()) == null, "mixed villager retained");
            synVillager = null;
        }
        synBoat.discard();
        check(synBoat.isRemoved() && level.getEntity(synBoat.getUUID()) == null, "synthetic boat retained");
        synBoat = null;
        player.teleportTo(24, -60, 90);
        if (synGun != null) synGun.outpostCrewCease();
    }

    private static Field field(Class<?> type, String name) {
        try {
            Field f = type.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static Object read(Field f, Object o) {
        try {
            return f.get(o);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
