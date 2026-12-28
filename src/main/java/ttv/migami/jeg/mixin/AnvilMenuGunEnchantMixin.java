package ttv.migami.jeg.mixin;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.ItemCombinerMenu;
import net.minecraft.world.inventory.ItemCombinerMenuSlotDefinition;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ttv.migami.jeg.gun.GunEnchantmentRules;
import ttv.migami.jeg.item.BulletproofArmorItem;

/**
 * Anvil: combining books or guns onto a gun may put Infinity and Mending together, and bulletproof armour takes nothing
 * but repair kits and a new name.
 */
@Mixin(AnvilMenu.class)
public abstract class AnvilMenuGunEnchantMixin extends ItemCombinerMenu {
    @Shadow
    @Final
    private DataSlot cost;

    @Unique
    private ItemStack jeg$enchantedItem = ItemStack.EMPTY;

    protected AnvilMenuGunEnchantMixin(MenuType<?> type, int containerId, Inventory inventory, ContainerLevelAccess access,
                                       ItemCombinerMenuSlotDefinition slots) {
        super(type, containerId, inventory, access, slots);
    }

    @Inject(method = "createResult", at = @At("HEAD"), cancellable = true)
    private void jeg$enterGunContext(CallbackInfo ci) {
        if (BulletproofArmorItem.blocksAnvil(this.inputSlots.getItem(0), this.inputSlots.getItem(1))) {
            this.resultSlots.setItem(0, ItemStack.EMPTY);
            this.cost.set(0);
            ci.cancel();
            return;
        }
        this.jeg$enchantedItem = this.inputSlots.getItem(0);
        GunEnchantmentRules.enter(this.jeg$enchantedItem);
    }

    @Inject(method = "createResult", at = @At("RETURN"))
    private void jeg$exitGunContext(CallbackInfo ci) {
        GunEnchantmentRules.exit(this.jeg$enchantedItem);
        this.jeg$enchantedItem = ItemStack.EMPTY;
    }
}
