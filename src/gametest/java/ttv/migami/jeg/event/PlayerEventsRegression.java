package ttv.migami.jeg.event;

import com.mojang.authlib.GameProfile;
import com.mojang.serialization.JsonOps;
import java.util.UUID;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.init.ModDataComponents;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.item.HappyGhastArmorEvents;
import ttv.migami.jeg.item.HappyGhastArmorHelper;

public final class PlayerEventsRegression {
    public static void run(ServerLevel level) {
        var player = new ServerPlayer(level.getServer(), level,
                new GameProfile(UUID.randomUUID(), "MedalProbe"), ClientInformation.createDefault());
        var victim = new Skeleton(EntityType.SKELETON, level);
        var arrow = new ItemStack(Items.ARROW);
        check(!GunEvents.isReplacedWeaponLoot(victim, arrow), "ordinary skeleton drops arrows");
        victim.addTag(GunEvents.JEG_GUNNER_TAG);
        check(GunEvents.isReplacedWeaponLoot(victim, arrow), "gunner arrows");
        check(!GunEvents.isReplacedWeaponLoot(victim, new ItemStack(Items.BONE)), "gunner bones");
        check(!MedalAwards.isKingslayer(victim), "ordinary gunner");
        victim.addTag(GunEvents.JEG_ELITE_GUNNER_TAG);
        check(MedalAwards.isKingslayer(victim), "elite gunner");

        var bullet = new BulletEntity(ModEntities.BULLET.get(), level);
        bullet.setOwner(player);
        bullet.setMedals(true, true, true);
        check(bullet.shouldSendMedals() && bullet.firedAsLastRound() && bullet.firedSilenced(), "enable medals for probe");
        victim.igniteForTicks(100);
        MedalAwards.recordBurn(bullet, victim);
        victim.setRemainingFireTicks(99);
        check(player.getUUID().equals(MedalAwards.takeBurn(victim, level.damageSources().onFire())), "burn credit");
        check(MedalAwards.takeBurn(victim, level.damageSources().onFire()) == null, "duplicate credit");
        MedalAwards.recordBurn(bullet, victim);
        victim.clearFire();
        victim.igniteForTicks(60);
        check(MedalAwards.takeBurn(victim, level.damageSources().onFire()) == null, "unrelated fire");
        MedalAwards.recordBurn(bullet, victim);
        victim.igniteForTicks(120);
        check(MedalAwards.takeBurn(victim, level.damageSources().onFire()) == null, "external ignition");
        MedalAwards.recordBurn(bullet, victim);
        check(MedalAwards.takeBurn(victim, level.damageSources().inFire()) == null, "contact damage");
        bullet.setMedals(false, false, false);
        MedalAwards.recordBurn(bullet, victim);
        check(MedalAwards.takeBurn(victim, level.damageSources().onFire()) == null, "disabled medals");

        var anvil = new AnvilMenu(1, player.getInventory());
        var vest = new ItemStack(ModItems.BULLETPROOF_VESTS.values().iterator().next().get());
        vest.setDamageValue(vest.getMaxDamage() / 2);
        anvil.getSlot(0).set(vest);
        anvil.getSlot(1).set(new ItemStack(ModItems.REPAIR_KIT.get()));
        check(!anvil.getSlot(2).getItem().isEmpty() && anvil.getSlot(2).getItem().getDamageValue() < vest.getDamageValue(), "kit repair");
        var enchantments = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var book = EnchantmentHelper.createBook(new EnchantmentInstance(enchantments.getOrThrow(Enchantments.MENDING), 1));
        anvil.getSlot(1).set(book);
        check(anvil.getSlot(2).getItem().isEmpty() && anvil.getCost() == 0, "book clears output and cost");
        anvil.getSlot(1).set(vest.copy());
        check(anvil.getSlot(2).getItem().isEmpty(), "vest merging blocked");
        anvil.getSlot(1).set(ItemStack.EMPTY);
        anvil.setItemName("Probe");
        check(!anvil.getSlot(2).getItem().isEmpty(), "rename");
        var vanilla = new AnvilMenu(2, player.getInventory());
        vanilla.getSlot(0).set(new ItemStack(Items.IRON_CHESTPLATE));
        vanilla.getSlot(1).set(book.copy());
        check(vanilla.getSlot(2).getItem().isEnchanted(), "vanilla enchanting");
        checkHarness(level);
    }

    private static void checkHarness(ServerLevel level) {
        var ghast = new HappyGhast(EntityType.HAPPY_GHAST, level);
        ghast.tickCount = 7;
        var harness = new ItemStack(ModItems.ARMORED_JOY_HARNESSES.values().iterator().next().get());
        HappyGhastArmorHelper.setPlating(harness, 1.0F);
        harness.set(ModDataComponents.ARMORED_HARNESS_REPAIR_COOLDOWN.get(), 140);
        ghast.setBodyArmorItem(harness);
        for (int i = 1; i <= 141; i++) {
            if (i == 38) {
                var ops = level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
                var saved = ItemStack.CODEC.encodeStart(ops, harness).getOrThrow();
                harness = ItemStack.CODEC.parse(ops, saved).getOrThrow();
                ghast = new HappyGhast(EntityType.HAPPY_GHAST, level);
                ghast.setBodyArmorItem(harness);
            }
            ghast.tickCount++;
            HappyGhastArmorEvents.onEntityTick(ghast);
            check(harness.getOrDefault(ModDataComponents.ARMORED_HARNESS_REPAIR_COOLDOWN.get(), -1)
                    == Math.max(0, 140 - i), "cooldown tick " + i);
            check(HappyGhastArmorHelper.getPlating(harness) == (i <= 140 ? 1.0F : 1.02F), "repair tick " + i);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
