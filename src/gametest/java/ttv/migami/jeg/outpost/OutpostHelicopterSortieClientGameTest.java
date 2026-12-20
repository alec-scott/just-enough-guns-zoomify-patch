package ttv.migami.jeg.outpost;

import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.ai.EnemyVehicleController;
import ttv.migami.jeg.vehicle.entity.FlakCannonEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public final class OutpostHelicopterSortieClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty normal");
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("forceload add -80 -112 48 32");
            server.runCommand("time set noon");
            server.runCommand("effect give @a minecraft:resistance infinite 4 true");
            server.runCommand("tp @a 0.5 -60 0.5 180 0");
            context.waitTicks(40);
            HeliDamage.run(context, server);
            if (Boolean.getBoolean("jeg.outpostHeliDamageOnly")) return;
            server.runCommand("tp @a 0.5 -60 0.5 180 0");
            context.waitTicks(20);
            server.runCommand("execute as @p at @s run jeg outpost demo airfield");
            server.runCommand("gamerule spawn_mobs true");
            context.waitTicks(40);
            server.runCommand("gamerule spawn_mobs false");
            server.runCommand("tp @a -35.5 -60 -87.5");
            var west = new Sortie("helipad_west", "ah6", 8);
            var east = new Sortie("helipad_east", "mi28", 40);
            server.runOnServer(s -> {
                west.inspect(s.overworld());
                east.inspect(s.overworld());
            });
            server.runCommand("gamemode survival @a");
            server.runCommand("execute as @p at @s run jeg outpost alert");
            while (server.computeOnServer(s -> west.sample(s.overworld(), false) | east.sample(s.overworld(), false)))
                context.waitTicks(2);
            check(!west.pilot.equals(east.pilot), "same pilot");
            // Outside the expanded Airfield detection margin, including its west perimeter.
            server.runCommand("tp @a -78.5 -60 -87.5");
            while (server.computeOnServer(s -> west.sample(s.overworld(), true) | east.sample(s.overworld(), true)))
                context.waitTicks(2);
            server.runCommand("gamemode creative @a");
            server.runCommand("forceload remove -80 -112 48 32");
            server.runCommand("tp @a 800 -60 800");
            awaitAircraft(context, server, west, east, false);
            server.runCommand("tp @a 0 -60 -80");
            awaitAircraft(context, server, west, east, true);
            LoggerFactory.getLogger("jeg-gametest").info("SORTIE RELOADED west={} east={}", west.asset, east.asset);
            west.takeOff(context, server);
            east.takeOff(context, server);
        }
    }

    private static void awaitAircraft(ClientGameTestContext context, TestServerContext server,
                                      Sortie west, Sortie east, boolean loaded) {
        for (int i = 0; i < 160; i++) {
            if (server.computeOnServer(s -> {
                var level = s.overworld();
                var site = site(level);
                for (var flight : new Sortie[]{west, east}) {
                    check(flight.asset.equals(site.assets.get(flight.key)) && !site.lostAssets.containsKey(flight.asset),
                            "slot changed on reload " + flight.key);
                    var entity = level.getEntity(flight.asset);
                    if (loaded ? !(entity instanceof VehicleEntity heli && heli.onGround() && !heli.isVehicle()
                            && heli.entityTags().contains("jeg_outpost_vehicle") && heli.vehicleEnergy() > 0)
                            : entity != null) return false;
                }
                return true;
            })) return;
            context.waitTicks(4);
        }
        throw new AssertionError("helicopter chunks failed to " + (loaded ? "load" : "unload"));
    }

    private static Site site(ServerLevel level) {
        Site site = OutpostSites.get(level).all.get(new BlockPos(-24, -61, -64));
        check(site != null && site.staffed, "airfield missing");
        return site;
    }

    private static final class Sortie {
        final String key, kind;
        final int x;
        UUID asset, pilot;
        int roster;
        long start, boarded, departed, recalled;
        double peakRange;
        boolean landed;

        Sortie(String key, String kind, int x) {
            this.key = key;
            this.kind = kind;
            this.x = x;
        }

        void inspect(ServerLevel level) {
            var site = site(level);
            asset = site.assets.get(key);
            roster = site.homes.size();
            check(asset != null && roster >= 12, "missing helicopter or guards " + key);
            var heli = (VehicleEntity) level.getEntity(asset);
            check(heli != null && heli.vehicleDataId().getPath().equals(kind) && !heli.isVehicle()
                    && heli.position().distanceTo(site.at(x, 1, -16).getBottomCenter()) <= 1.5
                    && heli.vehicleEnergy() > 0 && heli.vehicleEnergy() == heli.maxVehicleEnergy(), "bad deployment " + key);
            start = level.getGameTime();
        }

        void takeOff(ClientGameTestContext context, TestServerContext server) {
            server.runOnServer(s -> {
                var level = s.overworld();
                var player = level.players().getFirst();
                var heli = (VehicleEntity) level.getEntity(asset);
                player.teleportTo(heli.getX() + 2.5, heli.getY(), heli.getZ() + 2);
            });
            context.waitTicks(10);
            server.runOnServer(s -> {
                var level = s.overworld();
                var player = level.players().getFirst();
                var heli = (VehicleEntity) level.getEntity(asset);
                heli.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO);
                check(heli.getControllingPassenger() == player, key + " player could not take controls");
            });
            context.waitFor(mc -> mc.player.getVehicle() instanceof VehicleEntity v && v.getUUID().equals(asset));
            context.getInput().holdKey(options -> options.keyJump);
            try {
                int startup = context.computeOnClient(mc -> ((VehicleEntity) mc.player.getVehicle()).helicopterStartupTicks());
                context.waitTicks(startup + 100);
            } finally {
                context.getInput().releaseKey(options -> options.keyJump);
            }
            server.runOnServer(s -> {
                var level = s.overworld();
                var site = site(level);
                var player = level.players().getFirst();
                var heli = (VehicleEntity) level.getEntity(asset);
                double rise = heli.getY() - site.at(x, 1, -16).getY();
                check(heli.getControllingPassenger() == player && !heli.onGround() && rise > 4
                        && Boolean.TRUE.equals(site.lostAssets.get(asset)) && !heli.entityTags().contains("jeg_outpost_vehicle"),
                        key + " player takeoff or ownership transfer failed, rise=" + rise);
                LoggerFactory.getLogger("jeg-gametest").info("PLAYER TAKEOFF {} rise={} energy={}", kind, rise, heli.vehicleEnergy());
                player.stopRiding();
            });
            context.waitTicks(10);
        }

        private boolean sample(ServerLevel level, boolean returning) {
            if (landed) return false;
            Site site = site(level);
            long elapsed = level.getGameTime() - start;
            check(asset.equals(site.assets.get(key)) && site.homes.size() == roster, "asset or roster changed");
            var heli = (VehicleEntity) level.getEntity(asset);
            check(heli != null && heli.isAlive() && !heli.isWrecked(), "helicopter lost");
            for (String flak : new String[]{"flak_west", "flak_east"}) {
                var gun = (FlakCannonEntity) level.getEntity(site.assets.get(flak));
                check(gun != null && gun.orderedTarget() != heli && !OutpostVehicles.hostileAircraft(level, gun, heli),
                        flak + " treated helicopter as hostile");
            }
            peakRange = Math.max(peakRange, heli.position().distanceTo(site.center.getCenter()));
            check(peakRange <= 80, "outside patrol area " + peakRange);
            var pad = site.at(x, 1, -16).getBottomCenter();
            if (heli.isVehicle()) {
                check(heli.getPassengers().size() == 1 && heli.getControllingPassenger() instanceof Pillager, "invalid crew");
                UUID id = heli.getControllingPassenger().getUUID();
                if (pilot == null) {
                    pilot = id;
                    boarded = elapsed;
                    check(boarded <= 160 && site.homes.containsKey(id), "late or unknown pilot");
                }
                check(pilot.equals(id), "pilot changed");
            } else if (!returning) {
                check(pilot == null && elapsed <= 160, key + " failed boarding or early dismount " + elapsed + " " + OutpostResponse.routeStatus(heli));
            }
            if (!returning) {
                if (departed != 0) return false;
                check(elapsed <= (kind.equals("ah6") ? 440 : 600),
                        key + " failed to fly out " + heli.position() + " boarded=" + boarded
                                + " rotor=" + heli.propellerSpeed() + " " + OutpostResponse.routeStatus(heli));
                if (pilot == null || heli.onGround() || heli.getY() < pad.y + 8
                        || heli.position().subtract(pad).horizontalDistance() < 6) return true;
                departed = elapsed;
                LoggerFactory.getLogger("jeg-gametest").info("SORTIE AWAY {} tick={} pos={}", key, elapsed, heli.position());
                return false;
            }
            if (recalled == 0) recalled = elapsed;
            check(elapsed - recalled <= 640, key + " failed to return " + heli.position() + " rotor " + heli.propellerSpeed());
            if (heli.isVehicle()) return true;
            var guard = (Pillager) level.getEntity(pilot);
            check(guard != null && guard.isAlive() && !guard.isPassenger() && !guard.isNoAi() && !guard.noPhysics
                    && !guard.entityTags().contains(EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG), "pilot not back on foot");
            double error = heli.position().distanceTo(pad);
            float yaw = Math.abs(Mth.wrapDegrees(heli.getYRot() - 180));
            check(heli.onGround() && error <= 1.5 && yaw <= 10 && Math.abs(heli.roll()) <= 2
                    && Math.abs(heli.getXRot()) <= 2 && heli.propellerSpeed() <= .001
                    && !heli.entityTags().contains(EnemyVehicleController.ENEMY_VEHICLE_TAG), key + " bad landing " + error + " " + yaw);
            landed = true;
            LoggerFactory.getLogger("jeg-gametest").info("SORTIE COMPLETE {} boarded={} departed={} range={} returnTicks={} pad={} yaw={}",
                    key, boarded, departed, peakRange, elapsed - recalled, error, yaw);
            return false;
        }

    }

    /**
     * Pillager-fired helicopter weapons (an outpost driver or a raid crew) hit at PillagerVehicleDamage.SCALE once: rocket
     * direct hits through the round's damage, rocket blasts (vanilla's and the custom splash) and guided missiles (vanilla's
     * blast, living and vehicle splash) through a scale set at launch. A player in the same seat fires at full damage.
     */
    private static final class HeliDamage {
        private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("jeg-gametest");
        private static final float SCALE = ttv.migami.jeg.vehicle.util.PillagerVehicleDamage.SCALE;
        /** Horizontal distance from the impact to the shielded and open targets' feet. */
        private static final double SHIELD_DISTANCE = 4.0D;

        /** What the vehicle's fire path put on the projectile: its direct damage, and the blast scale (rocket) or damage scale (missile). */
        private record Shot(float direct, float blast) {}

        /** Total health lost by the shielded pig, exposed pig and LAV-25 across all blast damage calls. */
        private record Blast(float shielded, float open, float vehicle) {}

        static void run(ClientGameTestContext context, TestServerContext server) {
            server.runCommand("forceload add 300 300 820 340");
            server.runCommand("forceload add 300 400 820 440");
            context.waitTicks(20);
            String[][] cases = {{"ah6", "vehicle_70mm_rocket"}, {"mi28", "vehicle_80mm_rocket"}, {"mi28", "vehicle_9m120_driver_missile"}, {"tow", "vehicle_tow_missile"}};
            int column = 0;
            for (String[] c : cases) {
                Shot yard = fire(context, server, c[0], c[1], "yard", 320 + column * 120, 320);
                Shot raid = fire(context, server, c[0], c[1], "raid", 360 + column * 120, 320);
                Shot player = fire(context, server, c[0], c[1], "player", 400 + column * 120, 320);
                boolean missile = c[1].endsWith("_missile");
                LOG.info("HELI DAMAGE LAUNCH {} {} yard={} raid={} player={}", c[0], c[1], yard, raid, player);
                check(close(raid.blast, SCALE) && close(player.blast, 1F) && close(yard.blast, SCALE),
                        c[1] + " launch scale yard=" + yard.blast + " raid=" + raid.blast + " player=" + player.blast);
                if (!missile) {
                    check(close(raid.direct, player.direct * SCALE) && close(yard.direct, player.direct * SCALE),
                            c[1] + " direct yard=" + yard.direct + " player=" + player.direct);
                }
                Blast full = blast(context, server, c[1], player, 330 + column * 120, 420);
                Blast scaled = blast(context, server, c[1], yard, 390 + column * 120, 420);
                LOG.info("HELI DAMAGE BLAST {} full={} pillager={}", c[1], full, scaled);
                check(full.shielded > 1F && close(scaled.shielded / full.shielded, SCALE, 0.01F),
                        c[1] + " splash behind wall " + scaled.shielded + "/" + full.shielded);
                check(full.open >= full.shielded - 0.01F && close(scaled.open / full.open, SCALE, 0.01F),
                        c[1] + " open blast " + scaled.open + "/" + full.open);
                if (!missile) {
                    float peak = c[1].contains("80mm") ? 75F : 60F;
                    double radius = c[1].contains("80mm") ? 9D : 7D;
                    float expected = (float) (peak * (1D - SHIELD_DISTANCE / radius));
                    check(close(full.shielded, expected, 0.6F) && close(scaled.shielded, expected * SCALE, 0.6F),
                            c[1] + " splash " + full.shielded + "/" + scaled.shielded + " expected " + expected);
                    LOG.info("HELI DAMAGE SPLASH PEAK {} player={} pillager={}", c[1], peak, peak * scaled.shielded / full.shielded);
                }
                if (missile || c[1].equals("vehicle_80mm_rocket")) {
                    check(full.vehicle > 1F && close(scaled.vehicle / full.vehicle, SCALE, 0.03F),
                            c[1] + " vehicle " + scaled.vehicle + "/" + full.vehicle);
                }
                column++;
            }
            server.runCommand("forceload remove 300 300 820 340");
            server.runCommand("forceload remove 300 400 820 440");
            LOG.info("HELI DAMAGE COMPLETE");
        }

        /** Fires {@code weapon} from seat 0 of a fresh {@code kind} held up in the air, through the vehicle's own fire path. */
        private static Shot fire(ClientGameTestContext context, TestServerContext server, String kind, String weapon, String who, int x, int z) {
            int[] heliId = {-1};
            int[] shooterId = {-1};
            server.runOnServer(s -> {
                var level = s.overworld();
                var type = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getValue(ttv.migami.jeg.Reference.id(kind));
                var heli = (VehicleEntity) type.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
                heli.snapTo(x + 0.5, 40, z + 0.5, 0F, 0F);
                heli.setNoGravity(true);
                level.addFreshEntity(heli);
                heli.addEnergy(heli.maxVehicleEnergy());
                net.minecraft.world.entity.LivingEntity shooter;
                if (who.equals("player")) {
                    shooter = level.players().getFirst();
                    shooter.teleportTo(x + 0.5, 40, z + 0.5);
                } else {
                    var pillager = net.minecraft.world.entity.EntityType.PILLAGER.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
                    pillager.snapTo(x + 0.5, 40, z + 0.5, 0F, 0F);
                    pillager.setNoAi(true);
                    level.addFreshEntity(pillager);
                    if (who.equals("yard")) {
                        setYardDriver(heli, pillager);
                    } else {
                        pillager.addTag(EnemyVehicleController.ENEMY_VEHICLE_CREW_TAG);
                    }
                    shooter = pillager;
                }
                check(shooter.startRiding(heli) && heli.getControllingPassenger() == shooter, who + " could not take " + kind);
                heliId[0] = heli.getId();
                shooterId[0] = shooter.getId();
            });
            context.waitTicks(5);
            server.runOnServer(s -> {
                var level = s.overworld();
                var heli = (VehicleEntity) level.getEntity(heliId[0]);
                var shooter = (net.minecraft.world.entity.LivingEntity) level.getEntity(shooterId[0]);
                var weapons = heli.vehicleData().defaults().weapons();
                int slot = -1;
                for (int i = 0; i < weapons.size(); i++) {
                    if (weapons.get(i).weaponId().getPath().equals(weapon)) slot = i;
                }
                check(slot >= 0 && heli.selectAiWeaponForSeat(0, slot), kind + " cannot select " + weapon);
                heli.addAmmoForAi(weapons.get(slot).ammoId(), 4);
                heli.reloadAiVehicleWeapons();
                holdTrigger(heli, shooter);
            });
            Shot shot = null;
            for (int i = 0; i < 40 && shot == null; i++) {
                context.waitTicks(1);
                shot = server.computeOnServer(s -> {
                    var level = s.overworld();
                    var heli = (VehicleEntity) level.getEntity(heliId[0]);
                    var shooter = (net.minecraft.world.entity.LivingEntity) level.getEntity(shooterId[0]);
                    holdTrigger(heli, shooter);
                    if (shooter instanceof net.minecraft.server.level.ServerPlayer) heli.tick();
                    var box = heli.getBoundingBox().inflate(160);
                    for (var bullet : level.getEntitiesOfClass(ttv.migami.jeg.entity.BulletEntity.class, box, b -> b.getOwner() == shooter)) {
                        if (!bullet.getGunStats().id().getPath().equals(weapon)) continue;
                        heli.setAiWeaponControl(shooter, false, false);
                        var result = new Shot(bullet.getGunStats().damage(), bullet.blastScale());
                        // The crew gets out (the driver slot clears with it): what is in flight keeps the scale it left with.
                        shooter.stopRiding();
                        check(close(bullet.blastScale(), result.blast), weapon + " blast scale changed when its crew got out");
                        verifyDirectHit(level, bullet, result.direct, who, weapon, x, z);
                        return result;
                    }
                    for (var missile : level.getEntitiesOfClass(ttv.migami.jeg.vehicle.projectile.VehicleMissileEntity.class, box, m -> m.owner() == shooter)) {
                        heli.setAiWeaponControl(shooter, false, false);
                        var result = new Shot(0F, missile.damageScale());
                        shooter.stopRiding();
                        check(close(missile.damageScale(), result.blast), weapon + " damage scale changed when its crew got out");
                        missile.discard();
                        return result;
                    }
                    return null;
                });
            }
            check(shot != null, kind + " " + who + " fired no " + weapon);
            server.runOnServer(s -> {
                var level = s.overworld();
                for (int id : new int[]{shooterId[0], heliId[0]}) {
                    var e = level.getEntity(id);
                    if (e != null && !(e instanceof net.minecraft.server.level.ServerPlayer)) e.discard();
                }
                level.getEntitiesOfClass(net.minecraft.world.entity.Entity.class, new net.minecraft.world.phys.AABB(x - 200, -64, z - 200, x + 200, 200, z + 200),
                        e -> e instanceof ttv.migami.jeg.entity.BulletEntity || e instanceof ttv.migami.jeg.vehicle.projectile.VehicleMissileEntity)
                        .forEach(net.minecraft.world.entity.Entity::discard);
            });
            context.waitTicks(5);
            return shot;
        }

        private static void holdTrigger(VehicleEntity heli, net.minecraft.world.entity.LivingEntity shooter) {
            heli.setAiWeaponControl(shooter, true, false);
        }

        private static void setYardDriver(VehicleEntity heli, Pillager pillager) {
            try {
                var field = VehicleEntity.class.getDeclaredField("yardDriver");
                field.setAccessible(true);
                field.set(heli, pillager);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        }

        /**
         * Detonates the weapon on an obsidian pad: a fresh projectile carrying what the fire path set on {@code shot}, falling
         * onto the pad's centre, with the targets placed around it.
         */
        private static Blast blast(ClientGameTestContext context, TestServerContext server, String weapon, Shot shot, int x, int z) {
            int[] ids = new int[4];
            server.runCommand("fill " + (x - 14) + " -61 " + (z - 14) + " " + (x + 14) + " -61 " + (z + 14) + " minecraft:obsidian");
            server.runCommand("fill " + (x + 2) + " -60 " + (z - 3) + " " + (x + 2) + " -55 " + (z + 3) + " minecraft:obsidian");
            server.runOnServer(s -> {
                var level = s.overworld();
                ids[0] = pig(level, x + 0.5 + SHIELD_DISTANCE, z + 0.5).getId();
                ids[1] = pig(level, x + 0.5 - SHIELD_DISTANCE, z + 0.5).getId();
                var lav = (VehicleEntity) net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getValue(ttv.migami.jeg.Reference.id("lav25"))
                        .create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
                lav.snapTo(x + 0.5, -60, z - 8.5, 0F, 0F);
                level.addFreshEntity(lav);
                ids[2] = lav.getId();
                var owner = net.minecraft.world.entity.EntityType.PILLAGER.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
                owner.snapTo(x + 0.5, -60, z + 16.5, 180F, 90F);
                owner.setNoAi(true);
                owner.setPersistenceRequired();
                level.addFreshEntity(owner);
                ids[3] = owner.getId();
            });
            context.waitTicks(5);
            float[] before = health(server, ids);
            server.runOnServer(s -> {
                var level = s.overworld();
                var owner = (Pillager) level.getEntity(ids[3]);
                owner.setXRot(90F);
                var id = ttv.migami.jeg.Reference.id(weapon);
                if (weapon.endsWith("_missile")) {
                    var missile = new ttv.migami.jeg.vehicle.projectile.VehicleMissileEntity(level, owner, null,
                            new Vec3(x + 0.5, -59.0, z + 0.5), new Vec3(0, -1.5, 0), id);
                    missile.scaleDamage(shot.blast);
                    level.addFreshEntity(missile);
                } else {
                    var stats = ttv.migami.jeg.vehicle.util.VehicleWeaponStats.get(id);
                    var rocket = new ttv.migami.jeg.entity.BulletEntity(level, owner, stats, new Vec3(0, -2.0, 0), shot.direct, false);
                    rocket.scaleBlast(shot.blast);
                    rocket.initialisePosition(new Vec3(x + 0.5, -58.5, z + 0.5));
                    level.addFreshEntity(rocket);
                }
            });
            context.waitTicks(10);
            float[] after = health(server, ids);
            server.runOnServer(s -> {
                for (int id : ids) {
                    var e = s.overworld().getEntity(id);
                    if (e != null) e.discard();
                }
            });
            return new Blast(before[0] - after[0], before[1] - after[1], before[2] - after[2]);
        }

        private static net.minecraft.world.entity.LivingEntity pig(ServerLevel level, double x, double z) {
            var pig = net.minecraft.world.entity.EntityType.PIG.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
            pig.snapTo(x, -60, z, 0F, 0F);
            pig.setNoAi(true);
            pig.setPersistenceRequired();
            pig.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(2000);
            pig.setHealth(2000F);
            level.addFreshEntity(pig);
            return pig;
        }

        private static float[] health(TestServerContext server, int[] ids) {
            return server.computeOnServer(s -> {
                var level = s.overworld();
                return new float[]{
                        ((net.minecraft.world.entity.LivingEntity) level.getEntity(ids[0])).getHealth(),
                        ((net.minecraft.world.entity.LivingEntity) level.getEntity(ids[1])).getHealth(),
                        ((VehicleEntity) level.getEntity(ids[2])).vehicleHealth()};
            });
        }

        private static void verifyDirectHit(ServerLevel level, BulletEntity rocket, float expected,
                                            String crew, String weapon, int x, int z) {
            // Keep the target out of both area searches. All three calls use explosion damage sources.
            class Probe extends Cow {
                int hits;
                float damage;

                Probe(ServerLevel world) {
                    super(EntityType.COW, world);
                }

                @Override
                public boolean hurtServer(ServerLevel world, DamageSource source, float amount) {
                    hits++;
                    damage += amount;
                    return false;
                }
            }
            var target = new Probe(level);
            target.setPos(x + 0.5, 110, z + 0.5);
            rocket.setPos(target.position());
            try {
                var impact = BulletEntity.class.getDeclaredMethod("onHitEntity", EntityHitResult.class);
                impact.setAccessible(true);
                impact.invoke(rocket, new EntityHitResult(target));
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
            LOG.info("HELI DAMAGE DIRECT {} {} launch={} hit={}", weapon, crew, expected, target.damage);
            check(target.hits == 1 && expected > 0F && close(target.damage, expected),
                    weapon + " " + crew + " direct hit " + target.damage + " expected " + expected);
        }

        private static boolean close(float a, float b) {
            return close(a, b, 1.0E-4F);
        }

        private static boolean close(float a, float b, float tolerance) {
            return Math.abs(a - b) <= tolerance;
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
