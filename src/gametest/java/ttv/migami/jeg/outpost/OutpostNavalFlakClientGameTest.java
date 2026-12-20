package ttv.migami.jeg.outpost;

import java.util.Map;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleGroup;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.client.particle.FlareSmokeParticle;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.Bl132Entity;
import ttv.migami.jeg.vehicle.entity.Mk42Entity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.projectile.ShellEntity;
import ttv.migami.jeg.vehicle.util.PillagerVehicleDamage;

public final class OutpostNavalFlakClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");
    private static final int PAIRS = 24;
    private Mk42Entity gun;
    private VehicleEntity heli;
    private Pillager crew;
    private ShellEntity shot;
    private float before;
    private double initialRange;

    @Override
    public void runTest(ClientGameTestContext context) {
        context.runOnClient(mc -> mc.options.renderDistance().set(12));
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("difficulty normal");
            server.runCommand("gamemode survival @a");
            server.runCommand("tp @a 12.5 -60 8.5 0 -15");
            context.waitTicks(70);
            server.runOnServer(s -> setup(s.overworld()));
            for (int i = 0; i < 100; i++) {
                context.waitTick();
                if (server.computeOnServer(s -> approach(s.overworld()))) break;
            }
            server.runOnServer(s -> {
                check(shot != null && shot.isRemoved(), "no crew burst, shots=" + gun.shotsFired());
                double miss = Math.sqrt(heli.getBoundingBox().distanceToSqr(shot.position()));
                LOG.info("[naval-flak] AI range {} -> {}, HE tick {} at {}, miss {}, hull {} -> {}, shots {}",
                        initialRange, gun.distanceTo(heli), shot.tickCount, shot.position(), miss, before,
                        heli.vehicleHealth(), gun.shotsFired());
                check(shot.tickCount < 10 && miss > 0 && miss <= 4 && heli.vehicleHealth() < before
                        && gun.shotsFired() == 1 && gun.distanceTo(heli) < initialRange, "AI near miss");
                gun.outpostCrewCease();
                heli.discard();
            });
            context.waitTicks(3);
            context.runOnClient(mc -> {
                int count = puffs(mc.particleEngine, shot.position(), 8, null);
                LOG.info("[naval-flak] AI dark puffs received {}", count);
                check(count == 21, "one naval cloud");
                mc.particleEngine.clearParticles();
            });
            server.runOnServer(s -> controls(s.overworld(), s.getPlayerList().getPlayers().getFirst()));
            context.waitTicks(4);
            context.runOnClient(mc -> compare(mc.particleEngine));
        }
        LOG.info("[naval-flak] COMPLETE");
    }

    private void setup(ServerLevel level) {
        gun = ModEntities.MK42.get().create(level, EntitySpawnReason.COMMAND);
        gun.snapTo(0.5, -60, 0.5, 0, 0);
        gun.addTag(Mk42Entity.OUTPOST_TAG);
        level.addFreshEntity(gun);
        crew = EntityType.PILLAGER.create(level, EntitySpawnReason.COMMAND);
        crew.setPos(gun.position());
        crew.setNoAi(true);
        crew.addTag(OutpostDefences.GUNNER);
        crew.addTag("jeg_outpost_gun:" + gun.getUUID());
        crew.addTag("jeg_gunner_spawn_checked");
        level.addFreshEntity(crew);
        check(gun.boardOutpostDriver(crew), "board");
        gun.addEnergy(gun.maxVehicleEnergy());
        gun.outpostCrewEnsureAmmo(true);
        heli = ModEntities.AH6.get().create(level, EntitySpawnReason.COMMAND);
        heli.snapTo(0.5, -36, 108.5, 180, 0);
        level.addFreshEntity(heli);
        heli.setOnGround(true);
        check(gun.outpostCrewEngage(heli, 1) && gun.selectedShell(crew).warhead() == Mk42Entity.AP, "ground AP");
        heli.setOnGround(false);
        heli.setDeltaMovement(0, 0, -0.4);
        before = heli.vehicleHealth();
        initialRange = gun.distanceTo(heli);
        gun.layFor(heli);
        gun.getRandom().setSeed(2560L);
        check(gun.outpostCrewEngage(heli, 100) && gun.selectedShell(crew).warhead() == Mk42Entity.HE, "air HE");
    }

    private boolean approach(ServerLevel level) {
        if (shot == null) {
            for (Entity e : level.getAllEntities()) {
                if (e instanceof ShellEntity shell) {
                    shot = shell;
                    check(shell.warhead() == Mk42Entity.HE && shell.attack().applies(level.players().getFirst())
                            && PillagerVehicleDamage.scale(crew) == 0.5F, "HE attribution");
                    LOG.info("[naval-flak] outbound tick {} pos {} velocity {}", shot.tickCount,
                            shot.position(), shot.getDeltaMovement());
                }
            }
        }
        if (shot != null && shot.isRemoved()) return true;
        heli.setPos(0.5, -36, heli.getZ() - 0.4);
        heli.setDeltaMovement(0, 0, -0.4);
        return false;
    }

    private void controls(ServerLevel level, ServerPlayer player) {
        var phantom = EntityType.PHANTOM.create(level, EntitySpawnReason.COMMAND);
        phantom.setNoAi(true);
        phantom.setPos(3.5, -57, 9.5);
        level.addFreshEntity(phantom);
        check(!pass(level, crew, gun, Mk42Entity.HE, phantom.getBoundingBox().getCenter().add(-3, 0, 0)), "unsafe muzzle");
        Vec3 at = new Vec3(0.5, -30.5, 42.5);
        phantom.setPos(at.add(3, 0, 0));
        check(!pass(level, player, gun, Mk42Entity.AP, at), "AP proximity");
        var bl = ModEntities.BL132.get().create(level, EntitySpawnReason.COMMAND);
        check(!pass(level, player, bl, Bl132Entity.HE, at), "BL-132 early proximity");
        BlockPos wall = BlockPos.containing(at.add(1, 0, 0));
        level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
        check(!pass(level, player, gun, Mk42Entity.HE, at), "through wall");
        level.removeBlock(wall, false);
        phantom.discard();
        level.setBlockAndUpdate(BlockPos.containing(at), Blocks.BEDROCK.defaultBlockState());
        check(pass(level, player, gun, Mk42Entity.HE, at), "ordinary terrain impact");
        LOG.info("[naval-flak] muzzle, AP, BL-132, wall and ground controls complete");

        try {
            var standard = BulletEntity.class.getDeclaredMethod("burstPuff", ServerLevel.class, Vec3.class);
            standard.setAccessible(true);
            int count = BulletEntity.flakBursts;
            for (int i = 0; i < PAIRS; i++) {
                standard.invoke(null, level, point(i, false));
                Vec3 centre = point(i, true);
                var target = EntityType.PHANTOM.create(level, EntitySpawnReason.COMMAND);
                target.setPos(centre.add(3, 0, 0));
                level.addFreshEntity(target);
                check(pass(level, player, gun, Mk42Entity.HE, centre), "player HE");
                target.discard();
            }
            check(BulletEntity.flakBursts - count == PAIRS, "35 mm counter");
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static boolean pass(ServerLevel level, Entity owner, Entity launcher, ShellEntity.Warhead w, Vec3 point) {
        var shell = new ShellEntity(ModEntities.CANNON_SHELL.get(), level, owner, launcher, point.add(0, 0, -6),
                new Vec3(0, 0.06, 15), Mk42Entity.BALLISTICS, w);
        shell.tick();
        boolean burst = shell.isRemoved();
        if (!burst) shell.discard();
        return burst;
    }

    private static Vec3 point(int i, boolean naval) {
        return new Vec3((naval ? 1 : -1) * (10 + 16 * (i % 4)), -40 + 16 * (i / 4), 80);
    }

    private static void compare(ParticleEngine engine) {
        double[] sums = new double[2];
        for (int side = 0; side < 2; side++) {
            for (int i = 0; i < PAIRS; i++) {
                Vec3 centre = point(i, side == 1);
                double[] bounds = {centre.x, centre.x};
                int n = puffs(engine, centre, 7.9, bounds);
                check(n == (side == 0 ? 7 : 21), "dark puff count " + n + " at " + centre);
                sums[side] += bounds[1] - bounds[0];
            }
        }
        double ratio = sums[1] / sums[0];
        LOG.info("[naval-flak] {} pairs, mean X quad span blocks 35mm={} Mk42={} ratio={}",
                PAIRS, sums[0] / PAIRS, sums[1] / PAIRS, ratio);
        check(ratio > 1.3 && ratio < 2.4, "cloud width");
    }

    private static int puffs(ParticleEngine engine, Vec3 at, double radius, double[] bounds) {
        try {
            var field = ParticleEngine.class.getDeclaredField("particles");
            field.setAccessible(true);
            int count = 0;
            for (Object group : ((Map<?, ?>) field.get(engine)).values()) {
                for (var particle : ((ParticleGroup<?>) group).getAll()) {
                    if (!(particle instanceof FlareSmokeParticle puff)) continue;
                    Vec3 p = puff.getBoundingBox().getCenter();
                    if (at.distanceTo(p) > radius) continue;
                    count++;
                    if (bounds != null) {
                        bounds[0] = Math.min(bounds[0], p.x - puff.getQuadSize(0));
                        bounds[1] = Math.max(bounds[1], p.x + puff.getQuadSize(0));
                    }
                }
            }
            return count;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
