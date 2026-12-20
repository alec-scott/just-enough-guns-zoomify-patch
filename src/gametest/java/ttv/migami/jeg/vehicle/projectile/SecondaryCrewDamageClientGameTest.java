package ttv.migami.jeg.vehicle.projectile;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.util.PillagerVehicleDamage;

public class SecondaryCrewDamageClientGameTest implements FabricClientGameTest {
    private enum Profile { AC130, MAVERICK_D, MAVERICK_G }

    private record Blast(int delay, Vec3 centre, float power, float radius, boolean incendiary,
                         boolean visualOnly, float near, float far, Vec3 nearPush, Vec3 farPush,
                         boolean woolDestroyed, boolean obsidianSurvived) {}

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

    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            world.getServer().runCommand("gamemode creative @a");
            world.getServer().runCommand("tp @a 0 112 0");
            world.getServer().runCommand("forceload add -32 -32 32 32");
            world.getClientLevel().waitForChunksRender();
            world.getServer().runOnServer(server -> {
                Entity other = EntityType.VINDICATOR.create(server.overworld(), EntitySpawnReason.COMMAND);
                check(other != null && PillagerVehicleDamage.scale(other) == 1.0F
                        && PillagerVehicleDamage.scale(null) == 1.0F, "Non-pillager damage changed");
                for (Profile profile : Profile.values()) {
                    List<Blast> full = measure(server, profile, false);
                    List<Blast> half = measure(server, profile, true);
                    check(full.size() == half.size()
                            && full.size() == (profile == Profile.AC130 ? 4 : profile == Profile.MAVERICK_D ? 3 : 5),
                            "Unexpected cluster size for " + profile);
                    for (int i = 0; i < full.size(); i++) {
                        Blast a = full.get(i);
                        Blast b = half.get(i);
                        System.out.println("SecondaryCrewDamage " + profile + " full=" + a + " half=" + b);
                        check(a.delay == b.delay && a.centre.equals(b.centre) && a.power == b.power
                                && a.radius == b.radius && a.incendiary == b.incendiary && a.visualOnly == b.visualOnly,
                                "Blast geometry, timing or presentation changed");
                        check(a.nearPush.equals(b.nearPush) && a.farPush.equals(b.farPush), "Knockback changed");
                        check(a.obsidianSurvived && b.obsidianSurvived && a.woolDestroyed == b.woolDestroyed,
                                "Block effects changed");
                        if (a.visualOnly) {
                            check(a.near == 0 && b.near == 0 && a.nearPush.equals(Vec3.ZERO) && !a.woolDestroyed,
                                    "Visual-only flash affected entities or terrain");
                        } else {
                            check(a.near > a.far && a.far > 0 && a.woolDestroyed && a.nearPush.lengthSqr() > 0,
                                    "Expected damage falloff, knockback and block effects");
                            check(b.near == a.near * 0.5F && b.far == a.far * 0.5F, "Expected exactly 50% damage");
                        }
                    }
                }
            });
        }
    }

    private static List<Blast> measure(MinecraftServer server, Profile profile, boolean pillager) {
        ServerLevel level = server.overworld();
        Entity crew = pillager ? EntityType.PILLAGER.create(level, EntitySpawnReason.COMMAND)
                : server.getPlayerList().getPlayers().getFirst();
        Entity vehicle = ModEntities.AC130.get().create(level, EntitySpawnReason.COMMAND);
        check(crew.startRiding(vehicle, true, true), "Crew failed to mount");
        float scale = PillagerVehicleDamage.scale(crew);
        check(scale == (pillager ? 0.5F : 1.0F), "Unexpected launch scale for " + crew);
        ShellEntity shell = ModEntities.CANNON_SHELL.get().create(level, EntitySpawnReason.COMMAND);
        Entity direct = profile == Profile.AC130 ? shell : null;
        schedule(profile, level, shell, crew, scale);
        crew.stopRiding();
        check(!crew.isPassenger(), "Crew failed to dismount");
        List<Blast> result = new ArrayList<>();
        int start = (int) staticField("tick");
        try {
            for (Object pending : List.copyOf((List<?>) staticField("PENDING"))) {
                Vec3 centre = (Vec3) member(pending, "position");
                int at = (int) member(pending, "at");
                boolean flash = (boolean) member(pending, "visualOnly");
                BlockPos wool = BlockPos.containing(centre.add(0, 0, 1));
                BlockPos obsidian = BlockPos.containing(centre.add(0, 0, -1));
                level.setBlockAndUpdate(wool, Blocks.WHITE_WOOL.defaultBlockState());
                level.setBlockAndUpdate(obsidian, Blocks.OBSIDIAN.defaultBlockState());
                Probe near = new Probe(level, centre.add(1.5, 0, 0));
                Probe far = new Probe(level, centre.add(3.5, 0, 0));
                while ((int) staticField("tick") < at) {
                    SecondaryBlasts.onServerTick(server);
                }
                if (!flash) {
                    check(near.source != null && near.source.getDirectEntity() == direct
                            && near.source.getEntity() == (direct == null ? null : crew), "Damage attribution changed");
                }
                result.add(new Blast(at - start, centre, (float) member(pending, "power"),
                        (float) member(pending, "radius"), (boolean) member(pending, "incendiary"), flash,
                        near.damage, far.damage, near.getDeltaMovement(), far.getDeltaMovement(),
                        !level.getBlockState(wool).is(Blocks.WHITE_WOOL), level.getBlockState(obsidian).is(Blocks.OBSIDIAN)));
                near.discard();
                far.discard();
                level.removeBlock(wool, false);
                level.removeBlock(obsidian, false);
            }
            check(SecondaryBlasts.pending() == 0, "Secondary blasts remain queued");
        } finally {
            SecondaryBlasts.clear();
        }
        return result;
    }

    private static void schedule(Profile profile, ServerLevel level, ShellEntity shell, Entity crew, float scale) {
        Vec3 impact = new Vec3(0.5, 120.25, 0.5);
        RandomSource seed = RandomSource.create(93034L);
        if (profile == Profile.AC130) {
            SecondaryBlasts.afterAc130Impact(level, impact, seed, shell, crew, scale);
        } else {
            Identifier id = Reference.id(profile == Profile.MAVERICK_D ? "vehicle_agm65_missile" : "vehicle_agm65g_missile");
            SecondaryBlasts.afterImpact(level, id, impact, seed, scale);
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
