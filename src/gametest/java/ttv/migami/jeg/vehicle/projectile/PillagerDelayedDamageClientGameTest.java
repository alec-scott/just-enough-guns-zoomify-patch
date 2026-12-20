package ttv.migami.jeg.vehicle.projectile;

import java.lang.reflect.Method;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.Difficulty;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.util.PillagerPlayerDamage;

public class PillagerDelayedDamageClientGameTest implements FabricClientGameTest {
    private enum Profile { AC130, MAVERICK_D, MAVERICK_G }

    private static class Probe extends Cow {
        float damage;
        DamageSource source;

        Probe(ServerLevel level, Vec3 pos) {
            super(EntityType.COW, level);
            setPos(pos);
            level.addFreshEntity(this);
        }

        @Override
        public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
            damage += amount;
            this.source = source;
            return true;
        }
    }

    private enum Mode { FULL, HALF, CAPPED }
    private static Trial active;

    private static class Trial {
        ServerPlayer player;
        Entity crew;
        ShellEntity shell;
        Vec3 target, home;
        int due, start, elapsed, cooldown;
        Probe probe;
        float before, after;

        void contact(ServerLevel level) {
            if (player.level() != level || (int) staticField("tick") + 1 != due || probe != null) return;
            elapsed = level.getServer().getTickCount() - start;
            cooldown = player.invulnerableTime;
            before = player.getHealth();
            home = player.position();
            player.setPos(target);
            probe = new Probe(level, target);
        }

        void observe(MinecraftServer server) {
            if (probe == null || home == null || player.level().getServer() != server) return;
            after = player.getHealth();
            player.setPos(home);
            player.setDeltaMovement(Vec3.ZERO);
            probe.discard();
            home = null;
        }
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            if (active != null) active.contact(level);
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (active != null) active.observe(server);
        });
        try (var world = context.worldBuilder().create()) {
            var host = world.getServer();
            host.runCommand("difficulty hard");
            host.runCommand("gamemode survival @a");
            host.runCommand("gamerule natural_health_regeneration false");
            host.runCommand("forceload add -32 -32 32 32");
            context.waitTicks(80);
            for (Profile profile : Profile.values()) {
                if (profile != Profile.AC130) context.waitTicks(25); // Let the independent shot cool down.
                Trial full = new Trial();
                for (Mode mode : Mode.values()) {
                    Trial t = mode == Mode.FULL ? full : new Trial();
                    host.runOnServer(server -> launch(server, profile, mode, t));
                    context.waitTicks(65);
                    host.runOnServer(server -> verify(profile, mode, t, full));
                }
            }
            System.out.println("PillagerDelayedDamageClientGameTest COMPLETE");
        } finally {
            active = null;
        }
    }

    private static void launch(MinecraftServer server, Profile profile, Mode mode, Trial t) {
        ServerLevel level = server.overworld();
        ServerPlayer p = t.player = level.players().getFirst();
        check(level.getDifficulty() == Difficulty.HARD && !p.isCreative() && !p.isSpectator()
                && p.getArmorValue() == 0 && p.invulnerableTime <= 10, "Survival setup");
        p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(160);
        p.setHealth(160);
        t.crew = EntityType.PILLAGER.create(level, EntitySpawnReason.COMMAND);
        t.shell = ModEntities.CANNON_SHELL.get().create(level, EntitySpawnReason.COMMAND);
        var shot = mode == Mode.CAPPED ? PillagerPlayerDamage.shot(t.crew) : PillagerPlayerDamage.NONE;
        // Synthetic launch and primary. Keep the exact same damage source and primary loss in controls.
        try {
            var field = ShellEntity.class.getDeclaredField("attack");
            field.setAccessible(true);
            field.set(t.shell, shot);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        t.start = server.getTickCount();
        var source = level.damageSources().mobAttack((net.minecraft.world.entity.LivingEntity) t.crew);
        shot.hurt(p, source, 4);
        check(p.getHealth() == 154, "Primary HP " + p.getHealth());
        check(SecondaryBlasts.pending() == 0, "Unrelated queue");
        Vec3 impact = new Vec3(0.5, 240.25, 0.5);
        var seed = RandomSource.create(93034L);
        float scale = mode == Mode.FULL ? 1 : .5F;
        if (profile == Profile.AC130) {
            SecondaryBlasts.afterAc130Impact(level, impact, seed, t.shell, t.crew, scale);
        } else {
            var id = Reference.id(profile == Profile.MAVERICK_D ? "vehicle_agm65_missile" : "vehicle_agm65g_missile");
            SecondaryBlasts.afterImpact(level, id, impact, seed, scale, shot);
        }
        // Move into the final damaging event only, immediately before the real end-server-tick callback.
        var queue = (List<?>) staticField("PENDING");
        Object last = queue.getLast();
        t.due = (int) member(last, "at");
        t.target = ((Vec3) member(last, "position")).add(1.5, 0, 0);
        active = t;
    }

    private static void verify(Profile profile, Mode mode, Trial t, Trial full) {
        active = null;
        check(t.probe != null && t.home == null && SecondaryBlasts.pending() == 0, "Missing detonation");
        System.out.println("PillagerDelayedDamage " + profile + " " + mode + " tick+" + t.elapsed
                + " cooldown=" + t.cooldown + " target=" + t.target + " probe=" + t.probe.damage
                + " HP 160 -> 154 -> " + t.before + " -> " + t.after);
        check(t.before == 154 && t.elapsed > 10 && t.cooldown <= 10 && t.target.equals(full.target),
                "Timing or geometry");
        boolean ac = profile == Profile.AC130;
        DamageSource source = t.probe.source;
        check(t.probe.damage > 0 && source.getDirectEntity() == (ac ? t.shell : null)
                && source.getEntity() == (ac ? t.crew : null), "Contact or attribution");
        if (mode != Mode.FULL) check(t.probe.damage == full.probe.damage * .5F, "Legacy scale");
        if (mode != Mode.CAPPED) {
            check(t.after < t.before, "Uncapped player missed");
        } else {
            ServerPlayer p = t.player;
            check(t.after == 154 && p.getHealth() == 154, "Shot recharged");
            PillagerPlayerDamage.shot(t.crew).hurt(p,
                    p.damageSources().mobAttack((net.minecraft.world.entity.LivingEntity) t.crew), 4);
            System.out.println("PillagerDelayedDamage " + profile + " fresh HP " + p.getHealth());
            check(p.getHealth() == 148, "Fresh shot blocked");
        }
    }
    private static Object staticField(String name) {
        try {
            var field = SecondaryBlasts.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static Object member(Object target, String name) {
        try {
            Method getter = target.getClass().getDeclaredMethod(name);
            getter.setAccessible(true);
            return getter.invoke(target);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
