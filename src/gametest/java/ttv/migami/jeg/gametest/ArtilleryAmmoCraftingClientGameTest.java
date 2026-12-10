package ttv.migami.jeg.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.vehicle.entity.Bl132Entity;
import ttv.migami.jeg.vehicle.entity.HowitzerEntity;
import ttv.migami.jeg.vehicle.entity.Mk42Entity;
import ttv.migami.jeg.vehicle.entity.MortarEntity;
import ttv.migami.jeg.vehicle.entity.TowEntity;
import ttv.migami.jeg.vehicle.entity.Type63Entity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Guards against crafting-table recipe collisions (shell_5in_he vs shell_105mm_he, rocket_107mm_he vs mortar_round)
 * and verifies every crafted artillery round loads into its gun for a survival player.
 */
public class ArtilleryAmmoCraftingClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");

    @Override
    public void runTest(ClientGameTestContext context) {
        context.runOnClient(mc -> mc.options.renderDistance().set(8));
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            context.waitTicks(100);
            TestServerContext server = world.getServer();
            server.runCommand("gamemode survival @a");
            server.runCommand("time set noon");
            server.runCommand("gamerule doDaylightCycle false");
            server.runCommand("gamerule doMobSpawning false");
            server.runCommand("effect give @a minecraft:resistance infinite 255 true");
            server.runCommand("tp @a 0.5 -60 -6.5 0 0");
            context.waitTicks(10);

            // Craft every round through the real crafting recipe manager on the server.
            List<ItemStack> crafted5In = server.computeOnServer(s -> {
                ServerLevel level = s.overworld();
                var key5In = Map.of('I', Items.IRON_INGOT, 'T', Items.TNT, 'C', Items.COPPER_INGOT,
                        'G', Items.GUNPOWDER, 'B', Items.BLAZE_POWDER);
                ItemStack he = craft(level, new String[]{" I ", "ITI", " C "}, key5In, ModItems.SHELL_5IN_HE.get());
                ItemStack ap = craft(level, new String[]{"I", "I", "C"}, key5In, ModItems.SHELL_5IN_AP.get());
                ItemStack cm = craft(level, new String[]{"CTC", " T ", " G "}, key5In, ModItems.SHELL_5IN_CM.get());
                ItemStack gs = craft(level, new String[]{" B ", "BCB", " G "}, key5In, ModItems.SHELL_5IN_GS.get());
                return List.of(he, ap, cm, gs);
            });

            List<ItemStack> crafted105 = server.computeOnServer(s -> {
                ServerLevel level = s.overworld();
                var key105 = Map.of('I', Items.IRON_INGOT, 'T', Items.TNT, 'C', Items.COPPER_INGOT,
                        'S', ModItems.AMMO.get(Reference.id("smoke_grenade")).get());
                return List.of(
                        craft(level, new String[]{"I", "T", "C"}, key105, ModItems.SHELL_105MM_HE.get()),
                        craft(level, new String[]{"I", "S", "C"}, key105, ModItems.SHELL_105MM_SMOKE.get()));
            });

            List<ItemStack> crafted107 = server.computeOnServer(s -> {
                ServerLevel level = s.overworld();
                var key107 = Map.of('I', Items.IRON_INGOT, 'T', Items.TNT, 'C', Items.COPPER_INGOT, 'G', Items.GUNPOWDER);
                return List.of(
                        craft(level, new String[]{" I ", "ITI", " G "}, key107, ModItems.ROCKET_107MM_HE.get()),
                        craft(level, new String[]{"I", "I", "G"}, key107, ModItems.ROCKET_107MM_AP.get()),
                        craft(level, new String[]{"C", "T", "G"}, key107, ModItems.ROCKET_107MM_CM.get()));
            });

            ItemStack craftedAutocannon = server.computeOnServer(s -> craft(s.overworld(),
                    new String[]{"IC", "GG"}, Map.of('I', Items.IRON_INGOT, 'C', Items.COPPER_INGOT, 'G', Items.GUNPOWDER),
                    ModItems.AMMO.get(Reference.id("autocannon_shell")).get()));

            ItemStack craftedMortar = server.computeOnServer(s -> craft(s.overworld(),
                    new String[]{"I", "T", "G"},
                    Map.of('I', Items.IRON_INGOT, 'T', Items.TNT, 'G', Items.GUNPOWDER),
                    ModItems.MORTAR_ROUND.get()));

            ItemStack craftedTow = server.computeOnServer(s -> craft(s.overworld(),
                    new String[]{" E ", "IRI", " M "},
                    Map.of('E', Items.REDSTONE_TORCH, 'I', Items.IRON_INGOT,
                            'R', ModItems.AMMO.get(Reference.id("rocket")).get(),
                            'M', ModItems.MISSILE_ENGINE.get()),
                    ModItems.AMMO.get(Reference.id("medium_anti_ground_missile")).get()));

            // Mk42: all four crafted 5-inch shells load.
            testVehicleReload(context, server, ModEntities.MK42.get(), crafted5In, 150, new int[]{2, 2, 2, 2});
            // BL-132: all four crafted 5-inch shells load (up to 4 per gun, 2 crafted per slot -> 2 each).
            testVehicleReload(context, server, ModEntities.BL132.get(), crafted5In, 120, new int[]{2, 2, 2, 2});
            List<ItemStack> otherAp = List.of(craftedAutocannon, crafted107.get(1));
            testVehicleReload(context, server, ModEntities.MK42.get(), otherAp, 150, new int[4]);
            testVehicleReload(context, server, ModEntities.BL132.get(), otherAp, 120, new int[4]);
            checkNavalLabels(context, crafted5In, craftedAutocannon);
            // 105 mm Howitzer: crafted HE and smoke load.
            testVehicleReload(context, server, ModEntities.HOWITZER.get(), crafted105, 100, new int[]{1, 1});
            // Type 63: all three crafted 107 mm rockets load.
            testVehicleReload(context, server, ModEntities.TYPE63.get(), crafted107, 190, new int[]{3, 3, 3});
            // TOW: crafted ATGM loads.
            testVehicleReload(context, server, ModEntities.TOW.get(), List.of(craftedTow), 100, new int[]{1});

            // Mortar: crafted mortar round in survival inventory loads and fires on R.
            int mortarId = server.computeOnServer(s -> {
                var player = s.getPlayerList().getPlayers().get(0);
                player.getInventory().clearContent();
                player.getInventory().setItem(0, craftedMortar.copy());
                MortarEntity mortar = ModEntities.MORTAR.get().create(s.overworld(), EntitySpawnReason.COMMAND);
                mortar.snapTo(0.5D, -60.0D, 0.5D, 0.0F, 0.0F);
                s.overworld().addFreshEntity(mortar);
                player.startRiding(mortar, true, true);
                return mortar.getId();
            });
            context.waitTicks(MortarEntity.SETUP_TICKS + 2);
            context.getInput().pressKey(KeyBindings.RELOAD);
            context.waitTicks(40);
            boolean mortarFired = server.computeOnServer(s -> {
                var player = s.getPlayerList().getPlayers().get(0);
                int left = player.getInventory().getItem(0).getCount();
                var m = (MortarEntity) s.overworld().getEntity(mortarId);
                boolean fired = m != null && m.roundsFired() > 0;
                for (var e : s.overworld().getAllEntities()) {
                    if (e.getType() == ModEntities.MORTAR_ROUND.get()) {
                        e.discard();
                    }
                }
                player.stopRiding();
                if (m != null) m.discard();
                return fired && left == craftedMortar.getCount() - 1;
            });
            check(mortarFired, "crafted mortar_round must load and fire from survival inventory");
            LOGGER.info("[artillery-ammo-crafting] COMPLETE");
        } catch (Throwable failure) {
            LOGGER.error("[artillery-ammo-crafting] FAILED: {}", failure.getMessage());
            throw failure;
        }
    }

    private static ItemStack craft(ServerLevel level, String[] pattern, Map<Character, Item> key, Item expected) {
        int height = pattern.length;
        int width = pattern[0].length();
        List<ItemStack> items = new ArrayList<>(width * height);
        for (String row : pattern) {
            for (int c = 0; c < width; c++) {
                Item item = key.get(row.charAt(c));
                items.add(item == null ? ItemStack.EMPTY : new ItemStack(item));
            }
        }
        CraftingInput input = CraftingInput.of(width, height, items);
        var match = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, input, level)
                .orElseThrow(() -> new AssertionError("No crafting recipe matched for " + expected));
        check(level.players().getFirst().getRecipeBook().contains(match.id()),
                "Crafting table recipe must be listed in the player's recipe book: " + match.id());
        ItemStack result = match.value().assemble(input);
        check(result.is(expected), "Recipe for " + expected + " yielded " + result.getItem() + " instead");
        check(ItemStack.isSameItemSameComponents(result, new ItemStack(expected, result.getCount())),
                "Crafted " + expected + " differed in components from fresh ItemStack");
        return result;
    }

    private static void checkNavalLabels(ClientGameTestContext context, List<ItemStack> navalAmmo, ItemStack autocannonAmmo) {
        context.runOnClient(mc -> {
            CreativeModeTabs.tryRebuildTabContents(mc.level.enabledFeatures(), false, mc.level.registryAccess());
            for (ItemStack round : navalAmmo) {
                check(CreativeModeTabs.allTabs().stream().anyMatch(tab -> tab.contains(round)),
                        "Creative inventory must list " + round.getItem());
                var tooltip = round.getTooltipLines(Item.TooltipContext.of(mc.level), mc.player, TooltipFlag.NORMAL);
                LOGGER.info("[artillery-ammo-crafting] {} tooltip: {}", round.getHoverName().getString(),
                        tooltip.stream().map(line -> line.getString()).toList());
                check(tooltip.stream().map(line -> line.getString()).anyMatch(line ->
                                line.contains("Mk42") && line.contains("BL-132") && line.contains("YX-100") && line.contains("PLZ-05")
                                        && line.contains("Crafting Table") && !line.toLowerCase(java.util.Locale.ROOT).contains("naval")),
                        "The tooltip must list all four compatible vehicles and Crafting Table without naval-only wording: " + round.getHoverName().getString());
                String name = round.getHoverName().getString();
                check(name.startsWith("Artillery Shell: ") && !name.toLowerCase(java.util.Locale.ROOT).contains("naval")
                                && !name.contains("inch") && !name.contains("130") && !name.contains("mm"),
                        "The shared artillery shell must use a neutral calibre-free name: " + name);
            }
            // The mounts' weapon lists name the same family as the shell, not the gun's calibre (5"/54 vs 130 mm).
            for (String mount : new String[]{"mk42", "bl132", "plz05", "yx100"}) {
                for (String kind : new String[]{"he", "ap", "cm", "gs"}) {
                    var id = Reference.id("vehicle_" + mount + "_" + kind);
                    String label = net.minecraft.network.chat.Component.translatable("item.jeg." + id.getPath()).getString();
                    check(label.startsWith("Artillery ") && !label.toLowerCase(java.util.Locale.ROOT).contains("naval")
                                    && !label.contains("\"") && !label.contains("130"),
                            "Weapon label must name the shared artillery shell family: " + id + " -> " + label);
                    var stats = ttv.migami.jeg.vehicle.util.VehicleWeaponStats.get(id);
                    check(stats != null && Reference.id("shell_5in_" + kind).equals(stats.ammoItem()),
                            id + " must load the shared artillery shell, got " + (stats == null ? null : stats.ammoItem()));
                }
            }
            check(autocannonAmmo.getHoverName().getString().contains("Autocannon"),
                    "The 30 mm AP item name must identify it as autocannon ammunition");
            check(CreativeModeTabs.allTabs().stream().anyMatch(tab -> tab.contains(autocannonAmmo)),
                    "Creative inventory must still list the 30 mm AP shell");
        });
    }

    private static <T extends VehicleEntity> void testVehicleReload(ClientGameTestContext context, TestServerContext server,
            net.minecraft.world.entity.EntityType<T> type, List<ItemStack> craftedAmmo, int waitTicks, int[] minLoaded) {
        int id = server.computeOnServer(s -> {
            T gun = type.create(s.overworld(), EntitySpawnReason.COMMAND);
            gun.snapTo(0.5D, -60.0D, 0.5D, 0.0F, 0.0F);
            for (int i = 0; i < craftedAmmo.size(); i++) {
                gun.vehicleInventory().setItem(i, craftedAmmo.get(i).copy());
            }
            s.overworld().addFreshEntity(gun);
            check(s.getPlayerList().getPlayers().get(0).startRiding(gun, true, true),
                    "player must mount " + type.getDescription().getString());
            return gun.getId();
        });
        context.waitTicks(waitTicks);
        if (type == ModEntities.MK42.get() || type == ModEntities.BL132.get()) {
            context.runOnClient(mc -> mc.gui.getChat().clearMessages(false));
            context.takeScreenshot("naval_labels_" + net.minecraft.world.entity.EntityType.getKey(type).getPath() + "_" + craftedAmmo.size());
        }
        server.runOnServer(s -> {
            VehicleEntity gun = (VehicleEntity) s.overworld().getEntity(id);
            for (int slot = 0; slot < minLoaded.length; slot++) {
                int loaded = gun.vehicleWeaponSlotAmmo(slot);
                int minimum = minLoaded[slot];
                check(minimum == 0 ? loaded == 0 : loaded >= minimum, type.getDescription().getString() + " slot " + slot
                        + " expected " + (minimum == 0 ? "0" : "at least " + minimum) + ", got " + loaded);
            }
            s.getPlayerList().getPlayers().get(0).stopRiding();
            gun.discard();
        });
        context.waitTicks(5);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
