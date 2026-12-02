package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.ai.EnemyVehicleController;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleInput;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * What a vehicle costs the server (team order 2026-11-27-lav25-lavad/04-cost.md, method TRIAGE.md section 6). The
 * numbers are logged as "[server-cost]" lines for the Lead to compare against the +10 % rule; the test fails only when a
 * parked vehicle changes its synced data (a packet every tick).
 * <ol>
 *   <li><b>A. Isolated tick cost</b>, microseconds per entity: the server frozen, N vehicles of one type spawned apart
 *   on a flat platform, {@code VehicleEntity.tick()} called on the server thread {@link #WARM_PASSES} times and then
 *   timed for {@link #MEASURE_PASSES} passes, once parked and once driven (a crew mob in the driver seat, forward and
 *   a constant right turn). Parked, it also counts the ticks in which the synced entity data went dirty.</li>
 *   <li><b>B. Whole-server MSPT</b>: the overworld's tick, START to END, for {@link #B_TICKS} real ticks after a warm-up, per
 *   type, the types interleaved over {@link #B_ROUNDS} rounds, minus a round with no vehicle at all. It includes
 *   tracking and packets, which A leaves out.</li>
 *   <li><b>C. Seek held</b>: Mi-28s with a crew mob holding the seek key on their anti-air missile, against flying targets
 *   in range, measured as A.</li>
 * </ol>
 * Types are listed in {@link #KINDS}: add {@code lav25} and {@code lavad} there when they exist.
 */
public class VehicleServerCostClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");

    private record Kind(String id, Supplier<EntityType<? extends VehicleEntity>> type) {}

    /** The types measured. The LAV-25 is in; add the LAV-AD here once it is registered. */
    private static final List<Kind> KINDS = List.of(
            new Kind("lav150", ModEntities.LAV150::get),
            new Kind("lav25", ModEntities.LAV25::get),
            new Kind("bmp2", ModEntities.BMP2::get),
            new Kind("pickup_hmg", ModEntities.PICKUP_HMG::get));

    private static final int N = 16;
    private static final int SPACING = 24;
    private static final int GROUND_Y = -60;
    private static final int WARM_PASSES = 600;
    private static final int MEASURE_PASSES = 600;
    private static final int B_WARM_TICKS = 100;
    private static final int B_TICKS = 500;
    private static final int B_ROUNDS = 5;
    private static final int A_ROUNDS = 5;
    /** A B round whose empty-world baseline is this far above the other rounds' is dropped. */
    private static final double B_DROP_RATIO = 1.25D;
    private static final int SEEK_VEHICLES = 4;
    private static final int SEEK_TARGETS = 30;
    private static final String CREW_TAG = EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG;
    private static final VehicleInput DRIVE = new VehicleInput(true, false, false, true, false, false, false, false, false,
            false, false, false, -1, false, false, 0.0F, 0.0F);

    // Recording for B, written from the server thread, read from the test thread after the ticks have passed.
    private static volatile boolean recording;
    private static volatile List<VehicleEntity> driven = List.of();
    private static final long[] TICK_NANOS = new long[B_TICKS + 8];
    private static int tickCount;
    private static long tickStart;
    private static boolean hooked;

    private record Stats(double median, double p95) {
        static Stats of(long[] nanos, int count) {
            long[] sorted = Arrays.copyOf(nanos, count);
            Arrays.sort(sorted);
            return new Stats(sorted[count / 2] / 1000.0D, sorted[Math.min(count - 1, (int) (count * 0.95D))] / 1000.0D);
        }
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        StringBuilder failures = new StringBuilder();
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("gamerule advance_time false");
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("time set noon");
            server.runCommand("gamemode creative @a");
            server.runCommand("forceload add -80 -80 80 80");
            context.waitTicks(40);
            server.runCommand("fill -70 " + (GROUND_Y - 1) + " -70 70 " + (GROUND_Y - 1) + " 70 stone");
            server.runCommand("tp @a 0 " + (GROUND_Y + 1) + " 0");
            context.waitTicks(20);
            hook(server);

            // ---- A. Isolated tick cost, the types interleaved over A_ROUNDS rounds.
            LOG.info("[server-cost] A: isolated VehicleEntity.tick(), microseconds per entity ({} entities, {} timed passes, {} rounds; median of round medians, [min-max] of round medians)", N, MEASURE_PASSES, A_ROUNDS);
            server.runCommand("tick freeze");
            context.waitTicks(5);
            int kinds = KINDS.size();
            double[][][] aMed = new double[kinds][2][A_ROUNDS];
            double[][][] aP95 = new double[kinds][2][A_ROUNDS];
            double[][][] aCounts = new double[kinds][2][A_ROUNDS];
            double[][] aShare = new double[kinds][A_ROUNDS];
            double[][] aCollUs = new double[kinds][A_ROUNDS];
            int[] dirtyTotal = new int[kinds];
            for (int round = 0; round < A_ROUNDS; round++) {
                for (int k = 0; k < kinds; k++) {
                    Kind kind = KINDS.get(k);
                    for (int d = 0; d < 2; d++) {
                        boolean drive = d == 1;
                        double[] r = server.computeOnServer(s -> isolated(s.overworld(), kind, drive, false));
                        aMed[k][d][round] = r[0];
                        aP95[k][d][round] = r[1];
                        aCounts[k][d][round] = r[2];
                        if (!drive) {
                            dirtyTotal[k] += (int) r[3];
                        }
                    }
                    // Parked again with the collision timers on: the share of the tick the two collision queries are.
                    double[] timed = server.computeOnServer(s -> isolated(s.overworld(), kind, false, true));
                    aShare[k][round] = timed[4] / timed[5];
                    aCollUs[k][round] = timed[4];
                    dirtyTotal[k] += (int) timed[3];
                }
            }
            for (int k = 0; k < kinds; k++) {
                String id = KINDS.get(k).id();
                for (int d = 0; d < 2; d++) {
                    String mode = d == 1 ? "driven" : "parked";
                    LOG.info("[server-cost] A {} {}: median {} us {}, p95 {} us {}, ammo recomputes per entity per {} ticks {}{}", id, mode,
                            f(med(aMed[k][d])), range(aMed[k][d]), f(med(aP95[k][d])), range(aP95[k][d]), MEASURE_PASSES, f(med(aCounts[k][d])),
                            d == 0 ? ", dirty-ticks " + dirtyTotal[k] + " of " + (N * MEASURE_PASSES * A_ROUNDS * 2) : "");
                    LOG.info("[server-cost] A {} {} rounds: {}", id, mode, Arrays.toString(aMed[k][d]));
                    if (d == 0 && dirtyTotal[k] != 0) {
                        failures.append(id).append(" changed its synced data while parked: ").append(dirtyTotal[k]).append(" dirty ticks\n");
                    }
                }
                LOG.info("[server-cost] A {} parked collision queries (vehicle-vs-vehicle and OBB support): {} us per entity tick {}, share of the parked tick {} % {}", id,
                        f(med(aCollUs[k])), range(aCollUs[k]), f(med(aShare[k]) * 100.0D), range(scale(aShare[k], 100.0D)));
            }

            // ---- C. Seek held, the Mi-28 with and without the key, A_ROUNDS rounds interleaved.
            double[][] cMed = new double[2][A_ROUNDS];
            double[][] cP95 = new double[2][A_ROUNDS];
            double[][] cSearches = new double[2][A_ROUNDS];
            double[][] cLocked = new double[2][A_ROUNDS];
            double[][] cHeld = new double[2][A_ROUNDS];
            for (int round = 0; round < A_ROUNDS; round++) {
                for (int d = 0; d < 2; d++) {
                    boolean seek = d == 1;
                    double[] r = server.computeOnServer(s -> seekCase(s.overworld(), seek));
                    cMed[d][round] = r[0];
                    cP95[d][round] = r[1];
                    cSearches[d][round] = r[2];
                    cLocked[d][round] = r[3];
                    cHeld[d][round] = r[4];
                }
            }
            for (int d = 0; d < 2; d++) {
                LOG.info("[server-cost] C mi28 seek-{}: median {} us {}, p95 {} us {}, lock searches per vehicle per {} ticks {}, held-lock checks {}, locked ticks per vehicle {}", d == 1 ? "held" : "off",
                        f(med(cMed[d])), range(cMed[d]), f(med(cP95[d])), range(cP95[d]), MEASURE_PASSES, f(med(cSearches[d])), f(med(cHeld[d])), f(med(cLocked[d])));
                LOG.info("[server-cost] C mi28 seek-{} rounds: {}", d == 1 ? "held" : "off", Arrays.toString(cMed[d]));
            }
            server.runCommand("tick unfreeze");
            context.waitTicks(10);

            // ---- B. Whole-server MSPT, interleaved; a round whose empty baseline is off is dropped.
            LOG.info("[server-cost] B: overworld tick, microseconds ({} entities of one type, {} ticks after {} warm-up, {} rounds; median of kept round medians, [min-max])", N, B_TICKS, B_WARM_TICKS, B_ROUNDS);
            List<String> names = new ArrayList<>();
            names.add("none");
            KINDS.forEach(kind -> names.add(kind.id()));
            for (boolean drive : new boolean[] {false, true}) {
                double[][] medians = new double[names.size()][B_ROUNDS];
                double[][] p95s = new double[names.size()][B_ROUNDS];
                for (int round = 0; round < B_ROUNDS; round++) {
                    for (int index = 0; index < names.size(); index++) {
                        Kind kind = index == 0 ? null : KINDS.get(index - 1);
                        server.runOnServer(s -> {
                            recording = false;
                            driven = List.of();
                            if (kind != null) {
                                List<VehicleEntity> list = spawn(s.overworld(), kind, drive);
                                driven = drive ? list : List.of();
                            }
                        });
                        context.waitTicks(B_WARM_TICKS);
                        server.runOnServer(s -> {
                            tickCount = 0;
                            recording = true;
                        });
                        context.waitTicks(B_TICKS + 2);
                        Stats stats = server.computeOnServer(s -> {
                            recording = false;
                            return Stats.of(TICK_NANOS, Math.min(tickCount, B_TICKS));
                        });
                        medians[index][round] = stats.median();
                        p95s[index][round] = stats.p95();
                        server.runOnServer(s -> {
                            driven = List.of();
                            clear(s.overworld());
                        });
                        context.waitTicks(5);
                    }
                }
                List<Integer> kept = new ArrayList<>();
                for (int round = 0; round < B_ROUNDS; round++) {
                    double[] others = new double[B_ROUNDS - 1];
                    int n = 0;
                    for (int o = 0; o < B_ROUNDS; o++) {
                        if (o != round) {
                            others[n++] = medians[0][o];
                        }
                    }
                    if (medians[0][round] > B_DROP_RATIO * med(others)) {
                        LOG.info("[server-cost] B {}: round {} dropped, its empty-world baseline {} us is more than 25 % above the other rounds' {} us",
                                drive ? "driven" : "parked", round, f(medians[0][round]), f(med(others)));
                    } else {
                        kept.add(round);
                    }
                }
                for (int index = 0; index < names.size(); index++) {
                    double[] m = new double[kept.size()];
                    double[] p = new double[kept.size()];
                    double[] over = new double[kept.size()];
                    for (int i = 0; i < kept.size(); i++) {
                        int round = kept.get(i);
                        m[i] = medians[index][round];
                        p[i] = p95s[index][round];
                        over[i] = (medians[index][round] - medians[0][round]) / N;
                    }
                    LOG.info("[server-cost] B {} {}: median {} us {}, p95 {} us {}, per vehicle over empty {} us {} (rounds kept {}: {})",
                            names.get(index), drive ? "driven" : "parked", f(med(m)), range(m), f(med(p)), range(p),
                            index == 0 ? "-" : f(med(over)), index == 0 ? "" : range(over), kept.size(), Arrays.toString(m));
                }
            }
        }
        if (failures.length() > 0) {
            throw new AssertionError(failures.toString());
        }
    }

    private static synchronized void hook(TestServerContext server) {
        if (hooked) {
            return;
        }
        hooked = true;
        ServerTickEvents.START_LEVEL_TICK.register(level -> {
            if (recording && level.dimension() == Level.OVERWORLD) {
                for (VehicleEntity vehicle : driven) {
                    vehicle.setAiVehicleInput(DRIVE);
                }
                tickStart = System.nanoTime();
            }
        });
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            if (recording && level.dimension() == Level.OVERWORLD && tickCount < TICK_NANOS.length) {
                TICK_NANOS[tickCount++] = System.nanoTime() - tickStart;
            }
        });
        // Driven vehicles in the warm-up also need their input, before recording starts.
        ServerTickEvents.START_LEVEL_TICK.register(level -> {
            if (!recording && level.dimension() == Level.OVERWORLD) {
                for (VehicleEntity vehicle : driven) {
                    vehicle.setAiVehicleInput(DRIVE);
                }
            }
        });
    }

    private static double med(double[] values) {
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        int n = sorted.length;
        return n % 2 == 1 ? sorted[n / 2] : (sorted[n / 2 - 1] + sorted[n / 2]) / 2.0D;
    }

    private static String range(double[] values) {
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        return "[" + f(sorted[0]) + "-" + f(sorted[sorted.length - 1]) + "]";
    }

    private static double[] scale(double[] values, double factor) {
        double[] out = new double[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = values[i] * factor;
        }
        return out;
    }

    private static String f(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    /** N vehicles on a grid; driven ones get a crew mob in the driver's seat. */
    private static List<VehicleEntity> spawn(ServerLevel level, Kind kind, boolean drive) {
        List<VehicleEntity> list = new ArrayList<>();
        int side = (int) Math.ceil(Math.sqrt(N));
        for (int i = 0; i < N; i++) {
            VehicleEntity vehicle = kind.type().get().create(level, EntitySpawnReason.COMMAND);
            double x = ((i % side) - (side - 1) / 2.0D) * SPACING + 0.5D;
            double z = ((i / side) - (side - 1) / 2.0D) * SPACING + 0.5D;
            vehicle.snapTo(x, GROUND_Y, z, (i * 37) % 360, 0.0F);
            vehicle.addEnergy(vehicle.maxVehicleEnergy());
            level.addFreshEntity(vehicle);
            if (drive) {
                crew(level, vehicle);
            }
            list.add(vehicle);
        }
        return list;
    }

    private static Mob crew(ServerLevel level, VehicleEntity vehicle) {
        Mob mob = EntityType.VILLAGER.create(level, EntitySpawnReason.COMMAND);
        mob.snapTo(vehicle.getX(), vehicle.getY(), vehicle.getZ(), 0.0F, 0.0F);
        mob.setNoAi(true);
        mob.setInvulnerable(true);
        mob.addTag(CREW_TAG);
        level.addFreshEntity(mob);
        mob.startRiding(vehicle, true, true);
        return mob;
    }

    private static void clear(ServerLevel level) {
        List<Entity> remove = new ArrayList<>();
        for (Entity entity : level.getAllEntities()) {
            if (entity instanceof VehicleEntity || entity.entityTags().contains(CREW_TAG) || entity.entityTags().contains("jeg_cost_target")) {
                remove.add(entity);
            }
        }
        remove.forEach(Entity::discard);
    }

    /**
     * A: tick the vehicles by hand with the server frozen. Returns median us, p95 us, ammo recomputes per entity over the
     * timed passes, dirty-data ticks (parked), the collision-query us per entity tick (with {@code timeCollision}) and
     * the median again.
     */
    private static double[] isolated(ServerLevel level, Kind kind, boolean drive, boolean timeCollision) {
        clear(level);
        List<VehicleEntity> vehicles = spawn(level, kind, drive);
        long[] nanos = new long[N * MEASURE_PASSES];
        int count = 0;
        int dirty = 0;
        for (int pass = 0; pass < WARM_PASSES + MEASURE_PASSES; pass++) {
            boolean timed = pass >= WARM_PASSES;
            if (pass == WARM_PASSES) {
                CostCounters.rifleAmmoCounts = 0;
                CostCounters.collisionNanos = 0;
                CostCounters.timing = timeCollision;
            }
            for (VehicleEntity vehicle : vehicles) {
                if (drive) {
                    vehicle.setAiVehicleInput(DRIVE);
                }
                long start = System.nanoTime();
                vehicle.tickCount++; // the level counts it before ticking it; a bare tick() leaves tickCount at 0
                vehicle.tick();
                long took = System.nanoTime() - start;
                if (timed) {
                    nanos[count++] = took;
                }
                if (!drive) {
                    if (timed && vehicle.getEntityData().isDirty()) {
                        dirty++;
                    }
                    vehicle.getEntityData().packDirty();
                }
            }
        }
        CostCounters.timing = false;
        long counted = CostCounters.rifleAmmoCounts;
        long collisionNanos = CostCounters.collisionNanos;
        Stats stats = Stats.of(nanos, count);
        clear(level);
        return new double[] {stats.median(), stats.p95(), counted / (double) N, dirty,
                collisionNanos / 1000.0D / count, stats.median()};
    }

    /** C: Mi-28s whose crew holds the seek key on the 9M336 against flying targets in range. */
    private static double[] seekCase(ServerLevel level, boolean seek) {
        clear(level);
        List<VehicleEntity> vehicles = new ArrayList<>();
        List<Mob> crews = new ArrayList<>();
        for (int i = 0; i < SEEK_VEHICLES; i++) {
            VehicleEntity vehicle = ModEntities.MI28.get().create(level, EntitySpawnReason.COMMAND);
            vehicle.snapTo(i * 30 - 45, GROUND_Y, -40, 0.0F, 0.0F);
            vehicle.addEnergy(vehicle.maxVehicleEnergy());
            level.addFreshEntity(vehicle);
            crews.add(crew(level, vehicle));
            vehicles.add(vehicle);
        }
        for (int i = 0; i < SEEK_TARGETS; i++) {
            LivingEntity target = EntityType.ALLAY.create(level, EntitySpawnReason.COMMAND);
            target.snapTo(-45 + (i % 10) * 10, GROUND_Y + 25 + i % 7, 20 + (i / 10) * 15, 0.0F, 0.0F);
            ((Mob) target).setNoAi(true);
            target.setNoGravity(true);
            target.addTag("jeg_cost_target");
            level.addFreshEntity(target);
        }
        for (VehicleEntity vehicle : vehicles) {
            // The 9M336 is the third weapon in mi28.json (slot 2), seat 0.
            vehicle.selectAiWeaponForSeat(0, 2);
        }
        long[] nanos = new long[SEEK_VEHICLES * MEASURE_PASSES];
        int count = 0;
        int locked = 0;
        for (int pass = 0; pass < WARM_PASSES + MEASURE_PASSES; pass++) {
            if (pass == WARM_PASSES) {
                CostCounters.lookTargetSearches = 0;
                CostCounters.heldLockChecks = 0;
            }
            for (int i = 0; i < vehicles.size(); i++) {
                VehicleEntity vehicle = vehicles.get(i);
                vehicle.setAiWeaponControl(crews.get(i), false, seek);
                long start = System.nanoTime();
                vehicle.tickCount++; // the level counts it before ticking it; a bare tick() leaves tickCount at 0
                vehicle.tick();
                long took = System.nanoTime() - start;
                if (pass >= WARM_PASSES) {
                    nanos[count++] = took;
                    if (vehicle.hasMissileLock()) {
                        locked++;
                    }
                }
            }
        }
        Stats stats = Stats.of(nanos, count);
        clear(level);
        return new double[] {stats.median(), stats.p95(), CostCounters.lookTargetSearches / (double) SEEK_VEHICLES, locked / (double) SEEK_VEHICLES,
                CostCounters.heldLockChecks / (double) SEEK_VEHICLES};
    }
}
