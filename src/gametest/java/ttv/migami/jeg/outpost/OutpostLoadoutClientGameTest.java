package ttv.migami.jeg.outpost;

import com.mojang.serialization.JsonOps;
import java.util.*;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.EntityHitResult;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.entity.ai.GunAttackGoal;
import ttv.migami.jeg.init.ModDataComponents;
import ttv.migami.jeg.item.GunItem;
import ttv.migami.jeg.mixin.MobAccessor;
import ttv.migami.jeg.outpost.OutpostSites.Site;

public final class OutpostLoadoutClientGameTest implements FabricClientGameTest {
    private record Example(OutpostProfile profile, int variant, int slot) {}

    @Override
    public void runTest(ClientGameTestContext context) {
        var examples = survey();
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("difficulty hard");
            server.runCommand("gamemode survival @a");
            server.runCommand("gamerule natural_health_regeneration false");
            server.runCommand("tp @a 0.5 -60 0.5");
            context.waitTicks(80);
            server.runOnServer(s -> {
                var level = s.overworld();
                var battery = new OutpostProfile.Battery(new BlockPos(90, -61, 30), Rotation.CLOCKWISE_90);
                var coastal = new OutpostProfile(1, 77, OutpostRegion.PLAINS, 0, true, Optional.of(battery));
                var yard = OutpostSites.get(level).register(level, new BlockPos(52, -61, 30),
                        Rotation.COUNTERCLOCKWISE_90, 2, true, coastal);
                var saved = Site.CODEC.encodeStart(JsonOps.INSTANCE, yard).getOrThrow();
                var restored = Site.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow();
                var pier = battery.at(5, 5, 4);
                var close = OutpostLoadouts.weapon(restored, pier, 8, false);
                check(Set.of("custom_smg", "pump_shotgun").contains(close)
                        && close.equals(OutpostLoadouts.weapon(restored, pier, 4, false)), "battery home");
                for (int slot : List.of(0, 2)) {
                    check(OutpostLoadouts.weapon(restored, OutpostGuards.posts(restored).get(slot), slot, false)
                            .equals("semi_auto_rifle"), "coast rifle");
                }
                int offset = 0;
                for (var entry : examples.entrySet()) exercise(level, entry.getKey(), entry.getValue(), offset++);
            });
            LoggerFactory.getLogger("jeg-gametest").info("OutpostLoadout COMPLETE {}", examples.keySet());
        }
    }

    private static Map<String, Example> survey() {
        Map<String, Example> examples = new TreeMap<>();
        for (int variant = 1; variant <= 8; variant++) {
            int count = variant == Outposts.AIRFIELD ? 12 : variant == Outposts.CLIFF ? 7 : 8;
            for (var region : OutpostRegion.values()) {
                Set<List<String>> kits = new HashSet<>();
                int lmgs = 0;
                for (int seed = 0; seed < 128; seed++) {
                    var profile = new OutpostProfile(1, seed, region, 0, true, Optional.empty());
                    List<String> kit = new ArrayList<>();
                    int specialists = 0;
                    for (int slot = 0; slot < 3 * count; slot++) {
                        String gun = OutpostLoadouts.regional(profile, variant, slot);
                        check(gun.equals(OutpostLoadouts.regional(profile, variant, slot)), "unstable");
                        if (gun.equals("light_machine_gun")) {
                            check(variant == 2 && slot == 4, "support");
                            lmgs++;
                            specialists++;
                        }
                        if (gun.equals("bolt_action_rifle")) specialists++;
                        if (slot < count) {
                            kit.add(gun);
                            examples.putIfAbsent(gun, new Example(profile, variant, slot));
                        }
                    }
                    check(specialists <= 1 && new HashSet<>(kit).size() >= 3, kit.toString());
                    if (variant == 3 || variant == 5 || variant == 8) check(specialists == 1, "marksman");
                    if (variant == 8) check(kit.get(2).equals("pump_shotgun") && kit.get(3).equals("custom_smg")
                            && kit.get(6).equals("bolt_action_rifle"), "cliff");
                    if (variant == 4) {
                        for (int post : List.of(1, 3, 4, 5, 7))
                            check(Set.of("combat_pistol", "custom_smg").contains(kit.get(post)), "flight crew " + kit);
                        check(Collections.frequency(kit, "pump_shotgun") == 2, "hangar security");
                    }
                    kits.add(kit);
                }
                check(kits.size() >= 4, "uniform " + region + variant);
                if (variant == 2) check(lmgs >= 30 && lmgs <= 75, "LMG frequency " + lmgs);
            }
        }
        check(examples.size() == 11, examples.toString());
        return examples;
    }

    private static void exercise(ServerLevel level, String id, Example e, int offset) {
        var player = level.players().getFirst();
        var origin = player.blockPosition().offset(-29 + offset, -1, -24);
        var site = OutpostSites.get(level).register(level, origin, Rotation.NONE, e.variant, true, e.profile);
        site.staffed = true;
        site.expandedRoster = true;
        var home = OutpostGuards.posts(site).get(e.slot);
        var saved = Site.CODEC.encodeStart(JsonOps.INSTANCE, site).getOrThrow();
        var restored = Site.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow();
        check(OutpostLoadouts.weapon(restored, home, e.slot, false).equals(id), "reload " + id);
        for (int pass = 0; pass < 3; pass++) {
            if (pass == 1) {
                OutpostReinforcements.service(level, site, level.getGameTime());
            } else {
                check(OutpostGuards.spawn(level, site, home, home, e.slot, pass == 2), "spawn " + id);
            }
            check(site.homes.size() == 1 && site.responders.size() == (pass == 2 ? 1 : 0), "roster " + id + pass);
            var guard = (Pillager) level.getEntity(site.homes.keySet().iterator().next());
            fire(level, guard, player, id, pass);
            OutpostReinforcements.died(level, guard);
            guard.discard();
        }
    }

    private static void fire(ServerLevel level, Pillager guard, ServerPlayer player, String id, int pass) {
        player.setHealth(20);
        player.invulnerableTime = 0;
        check(level.getDifficulty() == Difficulty.HARD && !player.isCreative() && !player.isSpectator()
                && player.getArmorValue() == 0 && player.getHealth() == 20, "target");
        var stack = guard.getMainHandItem();
        var stats = ((GunItem) stack.getItem()).getStats();
        var ammo = ModDataComponents.GUN_AMMO.get();
        check(stats.id().getPath().equals(id) && stack.get(ammo) == stats.magazineSize(), "gear " + id);
        guard.setTarget(player);
        var goal = ((MobAccessor) guard).jeg$getGoalSelector().getAvailableGoals().stream()
                .map(g -> g.getGoal()).filter(g -> g instanceof GunAttackGoal<?>).findFirst().orElseThrow();
        check(goal.canUse(), "inactive " + id);
        goal.start();
        for (int i = 0; i < 80 && stack.get(ammo) == stats.magazineSize(); i++) goal.tick();
        goal.stop();
        var shots = level.getEntitiesOfClass(BulletEntity.class, guard.getBoundingBox().inflate(5), b -> b.getOwner() == guard);
        check(shots.size() == stats.projectileAmount() && stack.get(ammo) == stats.magazineSize() - 1, "fire " + id + shots.size());
        // Force the worst spread outcome while retaining the goal's shared trigger-pull budget.
        try {
            var hit = BulletEntity.class.getDeclaredMethod("onHitEntity", EntityHitResult.class);
            hit.setAccessible(true);
            for (var shot : shots) {
                shot.initialisePosition(player.getEyePosition().add(0, 0, -.5));
                hit.invoke(shot, new EntityHitResult(player, player.getEyePosition()));
                shot.discard();
            }
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
        float loss = 20 - player.getHealth();
        check(loss > 0 && loss <= 6.001, id + " damage " + loss);
        LoggerFactory.getLogger("jeg-gametest").info("OutpostLoadout {} pass={} shots={} loss={}", id, pass, shots.size(), loss);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
