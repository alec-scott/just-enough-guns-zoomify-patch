package ttv.migami.jeg.outpost;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.entity.vehicle.boat.Boat;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.Mk42Entity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.projectile.ShellEntity;

public final class OutpostMk42AimClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final Field TARGET = field(VehicleEntity.class, "outpostFireTarget");
    private static final Field YAW = field(VehicleEntity.class, "outpostErrorYaw");
    private static final Field PITCH = field(VehicleEntity.class, "outpostErrorPitch");
    private static final Field LAUNCHER = field(ShellEntity.class, "launcherId");
    private static final Field OWNER = field(ShellEntity.class, "ownerId");
    private static final BlockPos BATTERY = new BlockPos(0, -61, 60);
    private static final double BOAT_START = 164.5;

    private Site site;
    private Mk42Entity gun;
    private Pillager gunner;
    private Trial active;

    @Override
    public void runTest(ClientGameTestContext context) {
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            if (active != null && level == gun.level()) active.tick(level);
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (active != null && entity == active.player) active.logDamage("rider", source, amount);
            return true;
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, damage, blocked) -> {
            if (active != null && entity == active.player && damage > 0 && !blocked) active.recordRiderHit(source);
        });
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty normal");
            server.runCommand("gamerule spawn_mobs true");
            server.runCommand("gamerule do_daylight_cycle false");
            server.runCommand("time set noon");
            server.runCommand("forceload add -16 -16 63 175");
            server.runCommand("effect give @a minecraft:resistance infinite 4 true");
            server.runCommand("tp @a 24 -60 90");
            context.waitTicks(40);
            server.runOnServer(s -> stage(s.overworld()));
            for (int i = 0; i < 500 && !server.computeOnServer(s -> findCrew(s.overworld())); i++) {
                context.waitTick();
            }
            server.runOnServer(s -> check(gunner != null && gun.outpostOwned()
                    && gunner.entityTags().contains(OutpostDefences.GUNNER), "coastal gun lacked its recruited crew"));

            long[] seeds = {5123, 5134, 5127, 5136};
            for (int i = 0; i < seeds.length; i++) {
                long seed = seeds[i];
                boolean incoming = (i & 1) != 0;
                server.runOnServer(s -> {
                    ServerLevel level = s.overworld();
                    ServerPlayer player = level.players().getFirst();
                    restorePool(level);
                    active = new Trial(level, player, seed, incoming);
                });
                for (int tick = 0; tick < 1000 && !server.computeOnServer(s -> active.finished()); tick++) {
                    context.waitTick();
                }
                server.runOnServer(s -> {
                    Trial trial = active;
                    active = null;
                    trial.verify();
                });
                context.waitTicks(10);
            }
        }
        LOG.info("[mk42-aim] COMPLETE");
    }

    private void stage(ServerLevel level) {
        BlockPos origin = new BlockPos(0, -61, 0);
        place(level, "yard_depot", origin);
        place(level, "coast_battery", BATTERY);
        var profile = new OutpostProfile(2, 1, OutpostRegion.PLAINS, 2, true,
                Optional.of(new OutpostProfile.Battery(BATTERY, Rotation.NONE)));
        site = OutpostSites.get(level).register(level, origin, Rotation.NONE, 2, true, profile);
        site.staffed = true;
        site.expandedRoster = true;
    }

    private static void restorePool(ServerLevel level) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = 0; x <= 11; x++) {
            for (int z = 113; z <= 172; z++) {
                level.setBlockAndUpdate(pos.set(x, -63, z), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(pos.set(x, -62, z), Blocks.WATER.defaultBlockState());
                level.setBlockAndUpdate(pos.set(x, -61, z), Blocks.WATER.defaultBlockState());
            }
        }
    }

    private static void place(ServerLevel level, String name, BlockPos origin) {
        var id = Reference.id("outpost/v2/regional/" + name);
        var template = level.getStructureManager().get(id).orElseThrow();
        check(template.placeInWorld(level, origin, origin, new StructurePlaceSettings().setIgnoreEntities(true),
                level.getRandom(), Block.UPDATE_CLIENTS), "could not stage " + id);
    }

    private boolean findCrew(ServerLevel level) {
        UUID id = site.assets.get("mk42_coast");
        if (id == null || !(level.getEntity(id) instanceof Mk42Entity mount)
                || !(mount.getControllingPassenger() instanceof Pillager crew)) return false;
        gun = mount;
        gunner = crew;
        return true;
    }

    private record Error(float yaw, float pitch) {
        Error(Mk42Entity gun) {
            this((float) read(YAW, gun), (float) read(PITCH, gun));
        }

        double magnitude() {
            return Math.hypot(yaw / 2.5F, pitch / 1.5F);
        }
    }

    private final class Trial {
        private final ServerPlayer player;
        private final long seed;
        private final boolean incoming;
        private final RandomSource expectedRandom;
        private final ProbeBoat boat;
        private final Map<UUID, ShellEntity> rounds = new HashMap<>();
        private final Set<UUID> hits = new HashSet<>();
        private final Set<UUID> riderHits = new HashSet<>();
        private final Set<UUID> prior = new HashSet<>();
        private final Set<UUID> priorHits = new HashSet<>();
        private final int startShots = gun.outpostCrewShots();
        private Error previous;
        private UUID firstRound;
        private Entity lastTarget;
        private int shots, stableTicks, refreshes, hitAttempts, age, stoppedAt;
        private double lastSampleMagnitude;
        private double waterline;
        private double courseZ = BOAT_START;
        private double firstMountedRange = Double.NaN;
        private double lastMountedRange = Double.NaN;
        private boolean acquiredInWater;
        private String failure;

        Trial(ServerLevel level, ServerPlayer player, long seed, boolean incoming) {
            this.player = player;
            this.seed = seed;
            this.incoming = incoming;
            expectedRandom = RandomSource.create(seed);
            for (Entity entity : level.getAllEntities()) {
                if (entity instanceof ShellEntity shell && ours(shell)) prior.add(shell.getUUID());
            }
            boat = new ProbeBoat(level, this);
            boat.snapTo(5.5, -60.4, BOAT_START, 180, 0);
            check(level.addFreshEntity(boat) && player.startRiding(boat), "occupy trial boat");
            gun.getRandom().setSeed(seed);
        }

        void tick(ServerLevel level) {
            age++;
            if (age == 20) player.setGameMode(GameType.SURVIVAL);
            Entity target = (Entity) read(TARGET, gun);
            if (target != lastTarget) {
                LOG.info("[mk42-aim] seed={} target {} -> {} {}", seed, lastTarget, target, boatState());
                lastTarget = target;
            }
            for (Entity entity : level.getAllEntities()) {
                if (entity instanceof ShellEntity shell && ours(shell) && !prior.contains(shell.getUUID())) {
                    if (firstRound == null) firstRound = shell.getUUID();
                    if (rounds.putIfAbsent(shell.getUUID(), shell) == null) {
                        if (target == boat && player.getVehicle() == boat) {
                            lastMountedRange = gun.distanceTo(boat);
                            if (Double.isNaN(firstMountedRange)) firstMountedRange = lastMountedRange;
                        }
                        LOG.info("[mk42-aim] seed={} gun={} crew={} shell={} target={} {}",
                                seed, gun.getUUID(), gunner.getUUID(), shell.getUUID(), target, boatState());
                    }
                }
            }
            int fired = gun.outpostCrewShots() - startShots;
            if (target == boat) {
                Error sample = new Error(gun);
                if (Math.abs(sample.yaw()) > 2.5F || Math.abs(sample.pitch()) > 1.500001F) {
                    failure = "sample outside original spread: " + sample;
                }
                if (previous == null) {
                    acquiredInWater = boat.isInWater() && player.getVehicle() == boat;
                    waterline = boat.getY();
                    LOG.info("[mk42-aim] acquired seed={} incoming={} first={} z={}", seed, incoming, sample, boat.getZ());
                    if (!sample.equals(nextExpectedError()) || Math.abs(sample.yaw()) < 2.3F || sample.pitch() > -0.9F) {
                        failure = "first roll was not the seeded high miss: " + sample;
                    }
                } else if (fired != shots) {
                    refreshes++;
                    lastSampleMagnitude = sample.magnitude();
                    // ShellGunEntity draws two doubles per dispersion axis before refreshing the crew's aim.
                    for (int draw = 0; draw < 6; draw++) expectedRandom.nextDouble();
                    Error expected = nextExpectedError();
                    if (fired != shots + 1 || !sample.equals(expected) || sample.equals(previous)) {
                        failure = "fired without the next full-spread sample: " + sample + " expected " + expected;
                    }
                } else {
                    stableTicks++;
                    if (!sample.equals(previous)) failure = "sample changed without firing";
                }
                previous = sample;
            }
            if (incoming && previous != null && stoppedAt == 0 && !boat.isRemoved()) {
                // Keep the scripted approach at the acquired waterline so hull movement cannot submerge the boat.
                double advance = Math.min(0.16, courseZ - 124.5);
                courseZ -= advance;
                boat.setPos(5.5, waterline, courseZ);
                boat.setDeltaMovement(0, 0, -advance);
            }
            if (stoppedAt == 0 && previous != null && target != boat && hits.isEmpty()) {
                failure = "lost occupied boat after " + shots + " shots: " + boatState();
            }
            shots = fired;
            if (stoppedAt == 0 && (!hits.isEmpty() || shots >= 18 || age >= 610 || failure != null)) {
                stoppedAt = age;
                player.setGameMode(GameType.CREATIVE);
                gun.outpostCrewCease();
            }
        }

        private String boatState() {
            return "boat=" + boat.position() + " alive=" + boat.isAlive() + " water=" + boat.isInWater()
                    + " rider=" + player.getVehicle();
        }

        void logDamage(String victim, DamageSource source, float amount) {
            Entity direct = source.getDirectEntity();
            Object launcher = direct instanceof ShellEntity shell ? read(LAUNCHER, shell) : null;
            LOG.info("[mk42-aim] seed={} {} damage={} type={} direct={} attacker={} launcherId={} {}",
                    seed, victim, amount, source.getMsgId(), direct, source.getEntity(), launcher, boatState());
        }

        void recordRiderHit(DamageSource source) {
            if (source.getDirectEntity() instanceof ShellEntity shell && ours(shell)) {
                UUID id = shell.getUUID();
                if (prior.contains(id)) priorHits.add(id);
                else riderHits.add(id);
            }
        }

        private Error nextExpectedError() {
            return new Error((expectedRandom.nextFloat() * 2.0F - 1.0F) * 2.5F,
                    (expectedRandom.nextFloat() * 2.0F - 1.0F) * 2.5F * 0.6F);
        }

        boolean finished() {
            return stoppedAt > 0 && age - stoppedAt >= 5
                    && (age - stoppedAt >= 402 || rounds.values().stream().allMatch(Entity::isRemoved));
        }

        boolean ours(ShellEntity shell) {
            return (int) read(LAUNCHER, shell) == gun.getId() && (int) read(OWNER, shell) == gunner.getId();
        }

        void verify() {
            long unresolved = rounds.values().stream().filter(shell -> !shell.isRemoved()).count();
            Set<UUID> riderOnly = new HashSet<>(riderHits);
            riderOnly.removeAll(hits);
            LOG.info("[mk42-aim] seed={} incoming={} attempts={} shells={} hullAttempts={} hullHitUUIDs={} "
                            + "riderHitUUIDs={} riderOnly={} misses={} unresolved={} priorShells={} priorHits={} "
                            + "stableTicks={} refreshes={} lastNormalizedError={} mountedLaunchRange={} -> {}",
                    seed, incoming, shots, rounds.size(), hitAttempts, hits, riderHits, riderOnly.size(),
                    rounds.size() - hits.size() - riderOnly.size() - unresolved, unresolved, prior.size(), priorHits,
                    stableTicks, refreshes, lastSampleMagnitude, firstMountedRange, lastMountedRange);
            player.stopRiding();
            boat.discard();
            check(failure == null, "seed " + seed + ": " + failure);
            check(acquiredInWater && (!incoming || firstMountedRange - lastMountedRange >= 10.0),
                    "occupied boat acquisition or mounted travel between launches missing");
            check(gun.getControllingPassenger() == gunner && shots >= 2 && stableTicks > 0 && refreshes == shots,
                    "continuous crew shots did not refresh their aim");
            check(rounds.size() == shots && unresolved == 0 && rounds.keySet().containsAll(hits)
                    && rounds.keySet().containsAll(riderHits)
                    && !hits.isEmpty() && !hits.contains(firstRound) && rounds.values().stream().noneMatch(shell -> hits.contains(shell.getUUID())
                    && shell.tickCount <= 1), "no resolved damage from a later round");
        }
    }

    private static final class ProbeBoat extends Boat {
        private final Trial trial;

        ProbeBoat(ServerLevel level, Trial trial) {
            super(EntityType.OAK_BOAT, level, () -> Items.OAK_BOAT);
            this.trial = trial;
        }

        // The server steers the incoming trial boat, with a real mounted rider but no client steering packets.
        @Override
        public LivingEntity getControllingPassenger() {
            return trial != null && trial.incoming ? null : super.getControllingPassenger();
        }

        @Override
        public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
            trial.logDamage("boat", source, amount);
            boolean damaged = super.hurtServer(level, source, amount);
            if (source.getDirectEntity() instanceof ShellEntity shell && trial.ours(shell)) {
                UUID id = shell.getUUID();
                if (trial.prior.contains(id)) {
                    trial.priorHits.add(id);
                } else {
                    trial.hitAttempts++;
                    if (damaged) trial.hits.add(id);
                }
            }
            return damaged;
        }
    }

    private static Field field(Class<?> type, String name) {
        try {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
    }

    private static Object read(Field field, Object entity) {
        try {
            return field.get(entity);
        } catch (IllegalAccessException exception) {
            throw new AssertionError(exception);
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
