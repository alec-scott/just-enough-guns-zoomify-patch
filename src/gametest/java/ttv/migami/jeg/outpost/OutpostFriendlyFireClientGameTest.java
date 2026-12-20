package ttv.migami.jeg.outpost;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.gun.GunStats;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.data.subdata.VehicleWeaponInfo;
import ttv.migami.jeg.vehicle.entity.ShellGunEntity;
import ttv.migami.jeg.vehicle.entity.Mk42Entity;
import ttv.migami.jeg.vehicle.projectile.ShellEntity;
import ttv.migami.jeg.vehicle.util.VehicleWeaponStats;

public final class OutpostFriendlyFireClientGameTest implements FabricClientGameTest {
    private ServerLevel level;
    private OutpostSites sites;
    private ShellGunEntity gun;
    private Vec3 point;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("difficulty normal");
            server.runCommand("gamemode survival @a");
            context.waitTicks(80);
            server.runOnServer(s -> {
                try {
                    run(s.overworld());
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            });
        }
        System.out.println("OUTPOST FRIENDLY FIRE COMPLETE");
    }

    private void run(ServerLevel world) throws ReflectiveOperationException {
        level = world;
        sites = OutpostSites.get(level);
        var player = level.players().getFirst();
        point = player.position().add(0, 40, 0);
        var origin = player.blockPosition().above(40);
        var profile = new OutpostProfile(1, 1, OutpostRegion.OTHER, 0, false,
                java.util.Optional.of(new OutpostProfile.Battery(origin, Rotation.NONE)));
        var home = sites.register(level, origin, Rotation.NONE, 1, true, profile);
        var away = sites.register(level, origin.east(512), Rotation.NONE, 1, true);
        gun = ModEntities.PICKUP_ROCKET.get().create(level, EntitySpawnReason.COMMAND);
        gun.setPos(point.add(25, 0, 0));
        level.addFreshEntity(gun);
        sites.deployed(home, "pickup_west", gun.getUUID());
        var mk42 = ModEntities.MK42.get().create(level, EntitySpawnReason.COMMAND);
        mk42.addTag(Mk42Entity.OUTPOST_TAG);
        mk42.setPos(point.add(-25, 0, 0));
        level.addFreshEntity(mk42);
        sites.deployed(home, "mk42_coast", mk42.getUUID());
        var operator = member(null, -25, false);
        operator.removeTag(OutpostGuards.MARK);
        operator.addTag(OutpostDefences.GUNNER);
        operator.addTag("jeg_outpost_gun:" + mk42.getUUID());
        mk42.getPersistentData().putString("JegOutpostGunner", operator.getUUID().toString());
        if (!mk42.boardOutpostDriver(operator)) throw new AssertionError("Mk42 assignment");
        var impostor = member(null, -2, false);
        impostor.addTag(OutpostDefences.GUNNER);
        impostor.addTag("jeg_outpost_gun:" + mk42.getUUID());
        var shooter = member(home, 24, true);
        var guard = member(home, 0, false);
        var wave = member(home, 2, true);
        var foreign = member(away, 3, true);
        var unowned = member(null, 4, false);
        var crew = member(home, 23, false);
        if (!shooter.startRiding(gun, true, true)) throw new AssertionError("gunner");
        var direct = fire(shooter);
        var fallback = fire(shooter);
        var incoming = fire(shooter);
        var hull = fire(shooter);
        var assigned = fire(shooter);
        shooter.stopRiding();
        sites.guards.remove(shooter.getUUID());
        home.homes.remove(shooter.getUUID());
        shooter.discard();
        if (!crew.startRiding(gun, true, true)) throw new AssertionError("crew");
        burst(direct, point, guard);
        check("direct", guard, true);
        check("wave splash", wave, true);
        check("mismatched operator", impostor, false);
        check("foreign wave", foreign, false);
        check("unregistered tagged", unowned, false);
        burst(fallback, point, crew);
        check("crew fallback", crew, true);
        crew.stopRiding();
        burst(assigned, point, operator);
        check("Mk42 operator fallback", operator, true);
        var technical = gun;
        gun = mk42;
        var naval = fire(operator);
        operator.stopRiding();
        mk42.removeTag(Mk42Entity.OUTPOST_TAG);
        if (Outposts.guardOrigin(operator) != null) throw new AssertionError("captured assignment");
        burst(naval, point, wave);
        check("delayed Mk42 direct", wave, true);
        check("delayed Mk42 splash", guard, true);
        gun = technical;
        burst(incoming, player.position(), player);
        check("player", player, false);
        if (player.getMaxHealth() - player.getHealth() > 6) throw new AssertionError("cap");
        var enemy = ModEntities.YX100.get().create(level, EntitySpawnReason.COMMAND);
        enemy.setPos(point.add(-20, 0, 0));
        level.addFreshEntity(enemy);
        if (!player.startRiding(enemy, true, true)) throw new AssertionError("incoming tank");
        float before = enemy.vehicleHealth();
        burst(hull, enemy.position(), enemy);
        System.out.println("FRIENDLY FIRE occupied hull loss=" + (before - enemy.vehicleHealth()));
        if (enemy.vehicleHealth() >= before) throw new AssertionError("hull");
        player.stopRiding();
        var outsider = member(null, 23, false);
        if (!outsider.startRiding(gun, true, true)) throw new AssertionError("outsider");
        burst(fire(outsider), point.add(0, 20, 0), guard);
        check("unregistered shooter fallback", guard, false);
        outsider.stopRiding();
        if (!player.startRiding(gun, true, true)) throw new AssertionError("capture");
        var second = member(home, 1, false);
        burst(fire(player), point, wave);
        check("captured direct", wave, false);
        check("captured splash", second, false);
    }

    private Pillager member(OutpostSites.Site site, double offset, boolean wave) {
        var p = EntityType.PILLAGER.create(level, EntitySpawnReason.COMMAND);
        p.setNoAi(true);
        p.setPos(point.add(offset, 0, 0));
        p.addTag(OutpostGuards.MARK);
        if (site != null) {
            sites.guards.put(p.getUUID(), site);
            site.homes.put(p.getUUID(), p.blockPosition());
            if (wave) {
                site.responders.add(p.getUUID());
                p.addTag(OutpostFinalStand.MARK);
            }
        }
        if (!level.addFreshEntity(p)) throw new AssertionError("spawn");
        return p;
    }

    private ShellEntity fire(LivingEntity shooter) throws ReflectiveOperationException {
        var fire = ShellGunEntity.class.getDeclaredMethod("fireShell", ServerLevel.class, LivingEntity.class,
                VehicleWeaponInfo.class, GunStats.class, Vec3.class);
        fire.setAccessible(true);
        var weapon = gun.vehicleData().defaults().weapons().getFirst();
        System.out.println("FRIENDLY FIRE launcher=" + weapon.weaponId());
        fire.invoke(gun, level, shooter, weapon, VehicleWeaponStats.get(weapon.weaponId()), gun.position());
        var shell = level.getEntitiesOfClass(ShellEntity.class, gun.getBoundingBox().inflate(16)).getFirst();
        shell.setPos(point);
        return shell;
    }

    private void burst(ShellEntity shell, Vec3 pos, Entity target) throws ReflectiveOperationException {
        var burst = ShellEntity.class.getDeclaredMethod("burst", ServerLevel.class, Entity.class);
        burst.setAccessible(true);
        shell.setPos(pos);
        burst.invoke(shell, level, target);
    }

    private static void check(String name, LivingEntity target, boolean safe) {
        float loss = target.getMaxHealth() - target.getHealth();
        System.out.println("FRIENDLY FIRE " + name + " loss=" + loss);
        if (safe ? loss != 0 : loss <= 0) throw new AssertionError(name);
    }
}
