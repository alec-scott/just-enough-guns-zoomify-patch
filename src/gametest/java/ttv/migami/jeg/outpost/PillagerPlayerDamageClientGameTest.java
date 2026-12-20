package ttv.migami.jeg.outpost;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.impl.event.interaction.FakePlayerPacketListener;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.*;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.*;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.item.GunItem;
import ttv.migami.jeg.vehicle.data.subdata.VehicleWeaponInfo;
import ttv.migami.jeg.vehicle.entity.AutoDefenceEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.projectile.ShellEntity;
import ttv.migami.jeg.vehicle.util.VehicleWeaponStats;

/** Force deterministic collisions, retaining production projectile damage and ServerPlayer mitigation. */
public final class PillagerPlayerDamageClientGameTest implements FabricClientGameTest {
    private ServerLevel level;
    private ServerPlayer local;
    private Pillager guard;
    private Vec3 point;
    private final boolean baseline = "1".equals(System.getenv("JEG_DAMAGE_BASELINE"));
    private int failures;

    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("difficulty hard");
            server.runCommand("gamemode survival @a");
            server.runCommand("gamerule natural_health_regeneration false");
            context.waitTicks(80);
            server.runOnServer(s -> {
                level = s.overworld();
                local = level.players().getFirst();
                if (level.getDifficulty() != Difficulty.HARD || local.isCreative() || local.isSpectator()
                        || local.getHealth() != 20 || local.getArmorValue() != 0) throw new AssertionError("setup");
                point = local.position().add(0, 40, 0);
                guard = pillager();
                try {
                    rounds();
                    fallback();
                    defence();
                    tank();
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            });
            if (!baseline) {
                context.waitTicks(15);
                server.runOnServer(s -> {
                    float before = local.getHealth();
                    hit(guard, local, "bolt_action_rifle", 40, true);
                    measure("later", before - local.getHealth(), 1, 6);
                });
            }
            if (failures != 0) throw new AssertionError("damage checks failed " + failures);
            log("COMPLETE " + (baseline ? "BASELINE" : "MERGED"));
        }
    }

    private static void log(String message) {
        LoggerFactory.getLogger("jeg-gametest").info("[pillager-player] {}", message);
    }

    private void measure(String name, float loss, float min, float max) {
        boolean valid = loss >= min - .001 && loss <= max + .001;
        log(name + " loss=" + loss + " expected=" + min + ".." + max + " valid=" + valid);
        if (!valid && !baseline) failures++;
    }

    private Pillager pillager() {
        var p = EntityType.PILLAGER.create(level, EntitySpawnReason.COMMAND);
        p.setNoAi(true);
        p.setPos(point.add(0, 0, -12));
        level.addFreshEntity(p);
        return p;
    }

    // Only the network endpoint is simulated. Keep extra targets outside the entity index.
    private ServerPlayer player() {
        var p = new ServerPlayer(level.getServer(), level,
                new GameProfile(UUID.randomUUID(), "DamageProbe"), ClientInformation.createDefault());
        p.connection = new FakePlayerPacketListener(p);
        p.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
        p.setGameMode(GameType.SURVIVAL);
        if (!p.connection.hasClientLoaded() || p.getAbilities().invulnerable) throw new AssertionError("probe immune");
        p.setPos(point);
        return p;
    }

    private static void impact(BulletEntity b, LivingEntity victim, boolean head) {
        Vec3 at = victim.position().add(0, head ? victim.getEyeHeight() : .9, 0);
        b.initialisePosition(at.add(0, 0, -.5));
        if (victim.isBlocking() && b.getOwner() instanceof LivingEntity shooter) {
            var source = victim.damageSources().mobProjectile(b, shooter);
            log("shield yaw=" + victim.getYHeadRot() + " relative=" + source.getSourcePosition().subtract(victim.position())
                    + " projectile=" + source.is(net.minecraft.tags.DamageTypeTags.IS_PROJECTILE)
                    + " bypass=" + source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_SHIELD));
        }
        try {
            var collision = BulletEntity.class.getDeclaredMethod("onHitEntity", EntityHitResult.class);
            collision.setAccessible(true);
            collision.invoke(b, new EntityHitResult(victim, at));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private void hit(LivingEntity shooter, LivingEntity target, String gun, float damage, boolean head) {
        var stats = ((GunItem) BuiltInRegistries.ITEM.getValue(Reference.id(gun))).getStats();
        impact(new BulletEntity(level, shooter, stats, new Vec3(0, 0, 2),
                damage == 0 ? stats.damage() : damage, false), target, head);
    }

    private void shield(LivingEntity shooter, boolean front, float expected) throws ReflectiveOperationException {
        var shield = player();
        shield.setYRot(front ? 180 : 0);
        shield.setYHeadRot(shield.getYRot());
        shield.setItemSlot(EquipmentSlot.OFFHAND, Items.SHIELD.getDefaultInstance());
        shield.startUsingItem(InteractionHand.OFF_HAND);
        var remaining = LivingEntity.class.getDeclaredField("useItemRemaining");
        remaining.setAccessible(true);
        remaining.setInt(shield, shield.getUseItemRemainingTicks() - 10);
        if (!shield.isBlocking()) throw new AssertionError("shield setup");
        hit(shooter, shield, "bolt_action_rifle", 40, false);
        measure("shield " + shooter.getType() + (front ? " front" : " rear"), 20 - shield.getHealth(), expected, expected);
    }

    private void rounds() throws ReflectiveOperationException {
        String rifle = "bolt_action_rifle";
        var first = player();
        hit(guard, first, rifle, 0, true);
        measure("stock rifle head", 20 - first.getHealth(), .1f, 6);
        var second = player();
        hit(guard, second, rifle, 40, true);
        measure("second victim high head", 20 - second.getHealth(), 5.99f, 6);
        second.invulnerableTime = 0;
        hit(pillager(), second, rifle, 40, true);
        measure("two attackers", 20 - second.getHealth(), 11.99f, 12);
        var weak = player();
        hit(guard, weak, rifle, 2, false);
        measure("weak hard", 20 - weak.getHealth(), 3, 3);
        var armored = player();
        armored.setItemSlot(EquipmentSlot.CHEST, Items.DIAMOND_CHESTPLATE.getDefaultInstance());
        var update = LivingEntity.class.getDeclaredMethod("detectEquipmentUpdates");
        update.setAccessible(true);
        update.invoke(armored);
        if (armored.getArmorValue() != 8) throw new AssertionError("chestplate attributes");
        hit(guard, armored, rifle, 40, false);
        measure("armour", 20 - armored.getHealth(), .01f, 5.99f);
        var resistant = player();
        resistant.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 200, 0));
        hit(guard, resistant, rifle, 40, false);
        measure("resistance", 20 - resistant.getHealth(), 4.8f, 4.8f);
        var wounded = player();
        wounded.setHealth(4);
        hit(guard, wounded, rifle, 40, false);
        measure("wounded", 4 - wounded.getHealth(), 4, 4);
        for (String gun : new String[]{"pump_shotgun", "burst_rifle"}) {
            var p = player();
            for (int i = 0; i < 8 && p.isAlive(); i++) {
                p.invulnerableTime = 0;
                hit(guard, p, gun, 3, false);
            }
            measure(gun, 20 - p.getHealth(), 6, 6);
        }
        var zombie = EntityType.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
        zombie.setPos(guard.position());
        shield(guard, true, 0);
        shield(guard, false, 6);
        shield(zombie, true, 0);
        shield(zombie, false, 20);
        for (LivingEntity shooter : new LivingEntity[]{local, zombie}) {
            var p = player();
            hit(shooter, p, rifle, 40, true);
            measure("control " + shooter.getType(), 20 - p.getHealth(), 20, 20);
        }
        var arrow = new net.minecraft.world.entity.projectile.arrow.Arrow(level, guard,
                Items.ARROW.getDefaultInstance(), Items.CROSSBOW.getDefaultInstance());
        var p = player();
        p.hurtServer(level, level.damageSources().arrow(arrow, guard), 10);
        measure("vanilla arrow source", 20 - p.getHealth(), 7, 20);
        var cow = EntityType.COW.create(level, EntitySpawnReason.COMMAND);
        cow.setPos(point);
        hit(guard, cow, rifle, 40, true);
        measure("cow", 10 - cow.getHealth(), 10, 10);
    }

    private void fallback() throws ReflectiveOperationException {
        var event = OutpostVehicles.class.getDeclaredMethod("applyEvent", ServerLevel.class, Entity.class, ServerPlayer.class);
        event.setAccessible(true);
        var target = player();
        for (int i = 0; i < 128 && target.getHealth() == 20; i++) event.invoke(null, level, guard, target);
        measure("truck fallback", 20 - target.getHealth(), 3.6f, 3.6f);
        target.invulnerableTime = 0;
        hit(guard, target, "bolt_action_rifle", 40, true);
        measure("truck plus rifle", 20 - target.getHealth(), 6, 6);
        var ride = ModEntities.TRUCK.get().create(level, EntitySpawnReason.COMMAND);
        ride.setPos(point);
        level.addFreshEntity(ride);
        var rider = player();
        if (!rider.startRiding(ride, true, true)) throw new AssertionError("truck mount");
        float hp = ride.vehicleHealth();
        for (int i = 0; i < 128 && ride.vehicleHealth() == hp; i++) event.invoke(null, level, guard, rider);
        measure("truck hull", hp - ride.vehicleHealth(), 2.4f, 2.4f);
        measure("truck rider", 20 - rider.getHealth(), 0, 0);
        rider.stopRiding();
        ride.discard();
    }

    private void defence() throws ReflectiveOperationException {
        capture(ModEntities.SENTRY.get().create(level, EntitySpawnReason.COMMAND),
                ttv.migami.jeg.vehicle.entity.SentryEntity.OUTPOST_TAG);
        capture(ModEntities.FLAK.get().create(level, EntitySpawnReason.COMMAND),
                ttv.migami.jeg.vehicle.entity.FlakCannonEntity.OUTPOST_TAG);
    }

    private void capture(AutoDefenceEntity gun, String tag) throws ReflectiveOperationException {
        gun.setPos(point.add(0, 0, -8));
        gun.addTag(tag);
        level.addFreshEntity(gun);
        var weapon = gun.vehicleData().defaults().weapons().getFirst();
        var stats = VehicleWeaponStats.get(weapon.weaponId());
        var order = AutoDefenceEntity.class.getDeclaredField("orderingRound");
        var configure = AutoDefenceEntity.class.getDeclaredMethod("configureVehicleRound",
                BulletEntity.class, VehicleWeaponInfo.class);
        order.setAccessible(true);
        configure.setAccessible(true);
        var p = player();
        gun.orderPillagerCrewFire(p, 30, 4);
        gun.cancelOrder();
        if (gun.orderedTarget() != null) throw new AssertionError("cancel " + tag);
        gun.orderPillagerCrewFire(p, 1, 4);
        gun.tickCount++;
        if (gun.orderedTarget() != null) throw new AssertionError("expiry " + tag);
        gun.orderPillagerCrewFire(p, 30, 4);
        gun.orderTarget(p, 30, 4);
        var generic = new BulletEntity(level, gun, stats, Vec3.ZERO, 12);
        order.set(gun, p);
        configure.invoke(gun, generic, weapon);
        order.set(gun, null);
        var control = player();
        impact(generic, control, false);
        measure(tag + " generic replacement", 20 - control.getHealth(), 12, 12);
        gun.orderPillagerCrewFire(p, 30, 4);
        var auto = new BulletEntity(level, gun, stats, Vec3.ZERO, 32);
        configure.invoke(gun, auto, weapon);
        var ordered = new BulletEntity(level, gun, stats, Vec3.ZERO, 32);
        order.set(gun, p);
        configure.invoke(gun, ordered, weapon);
        order.set(gun, null);
        var pilot = player();
        if (!pilot.startRiding(gun, true, true) || gun.orderedTarget() != null || gun.entityTags().contains(tag))
            throw new AssertionError("capture " + tag);
        var manual = new BulletEntity(level, pilot, stats, Vec3.ZERO, 32);
        configure.invoke(gun, manual, weapon);
        impact(ordered, p, false);
        measure(tag + " ordered after capture", 20 - p.getHealth(), 6, 6);
        pilot.stopRiding();
        p.invulnerableTime = 0;
        impact(manual, p, false);
        measure(tag + " player after capture", 14 - p.getHealth(), 14, 14);
        var other = player();
        impact(auto, other, false);
        measure(tag + " autonomous", 20 - other.getHealth(), 20, 20);
        gun.discard();
    }

    private void tank() throws ReflectiveOperationException {
        var driver = VehicleEntity.class.getDeclaredField("yardDriver");
        driver.setAccessible(true);
        var burst = ShellEntity.class.getDeclaredMethod("burst", ServerLevel.class, Entity.class);
        burst.setAccessible(true);
        var split = ShellEntity.class.getDeclaredMethod("dispense", ServerLevel.class);
        split.setAccessible(true);
        var gun = ModEntities.YX100.get().create(level, EntitySpawnReason.COMMAND);
        gun.setPos(point.add(25, 0, 0));
        level.addFreshEntity(gun);
        gun.addEnergy(gun.maxVehicleEnergy());
        driver.set(gun, guard);
        gun.outpostCrewEnsureAmmo(true);
        var pilot = player();
        var shared = player();
        for (int slot : new int[]{0, 1, 2}) {
            LivingEntity shooter = slot == 1 ? pilot : guard;
            LivingEntity replacement = slot == 1 ? guard : pilot;
            if (!shooter.isPassenger() && !shooter.startRiding(gun, true, true)) throw new AssertionError("seat");
            {
                // Skip reload to test the same barrel within the guard damage window.
                var fire = ttv.migami.jeg.vehicle.entity.ShellGunEntity.class.getDeclaredMethod("fireShell",
                        ServerLevel.class, LivingEntity.class, VehicleWeaponInfo.class,
                        ttv.migami.jeg.gun.GunStats.class, Vec3.class);
                fire.setAccessible(true);
                var weapon = gun.vehicleData().defaults().weapons().get(slot == 2 ? 2 : 0);
                fire.invoke(gun, level, shooter, weapon, VehicleWeaponStats.get(weapon.weaponId()), gun.position());
            }
            var shell = level.getEntitiesOfClass(ShellEntity.class, gun.getBoundingBox().inflate(16)).getFirst();
            var owner = ShellEntity.class.getDeclaredField("ownerId");
            owner.setAccessible(true);
            if (owner.getInt(shell) != shooter.getId()) throw new AssertionError("wrong shooter");
            shooter.stopRiding();
            if (!replacement.startRiding(gun, true, true)) throw new AssertionError("swap");
            log("shot=" + slot + " fired=" + shooter.getType() + "#" + shooter.getId()
                    + " now seated=" + replacement.getType() + "#" + replacement.getId());
            var target = slot == 2 || (baseline && !shared.isAlive()) ? player() : shared;
            float before = target.getHealth();
            shell.setPos(point);
            if (slot == 2) {
                split.invoke(shell, level);
                var children = level.getEntitiesOfClass(ShellEntity.class, shell.getBoundingBox().inflate(5));
                if (children.isEmpty()) throw new AssertionError("cluster");
                for (var child : children) {
                    child.setPos(point);
                    target.invulnerableTime = 0;
                    burst.invoke(child, level, target);
                }
                measure("cluster", 20 - target.getHealth(), .1f, 6);
            } else {
                if (slot == 0) shell.setPos(local.position().add(1, .5, 0));
                burst.invoke(shell, level, target);
                measure("tank sequence " + slot, before - target.getHealth(), slot == 0 ? 5.99f : 7, slot == 0 ? 6 : 20);
                if (slot == 0) {
                    log("connected survival HP 20 -> " + local.getHealth());
                    measure("splash", 20 - local.getHealth(), .1f, 6);
                }
            }
        }
        pilot.stopRiding();
        gun.discard();
    }
}
