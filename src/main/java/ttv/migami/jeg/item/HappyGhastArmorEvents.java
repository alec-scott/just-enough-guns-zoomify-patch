package ttv.migami.jeg.item;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.entity.living.LivingEquipmentChangeEvent;

public final class HappyGhastArmorEvents {
    private record Status(int plating, int max, long tick) {}

    private static final Map<HappyGhast, Status> LAST_STATUS = new WeakHashMap<>();

    private HappyGhastArmorEvents() {}

    public static void onEquipmentChanged(LivingEquipmentChangeEvent event) {
        if (!(event.getEntity() instanceof HappyGhast ghast) || ghast.level().isClientSide()
                || event.getSlot() != EquipmentSlot.BODY) {
            return;
        }
        ItemStack from = event.getFrom();
        ItemStack to = event.getTo();
        if (!HappyGhastArmorHelper.isArmoredHarness(from) && !HappyGhastArmorHelper.isArmoredHarness(to)) {
            return;
        }
        HappyGhastArmorHelper.syncAbsorption(ghast);
        if (Math.round(HappyGhastArmorHelper.getPlating(from)) != Math.round(HappyGhastArmorHelper.getPlating(to))
                || HappyGhastArmorHelper.getMaxPlating(from) != HappyGhastArmorHelper.getMaxPlating(to)) {
            notifyPassengers(ghast);
        }
    }

    public static void onEntityTick(Entity entity) {
        if (!(entity instanceof HappyGhast ghast) || ghast.level().isClientSide()) {
            return;
        }

        if (HappyGhastArmorHelper.hasHarnessEquipped(ghast)) {
            boolean repaired = HappyGhastArmorHelper.tickAutoRepair(ghast);
            if (!repaired) {
                HappyGhastArmorHelper.syncAbsorption(ghast);
            }
            if (ghast.isVehicle()) {
                Status last = LAST_STATUS.get(ghast);
                if (last == null || ghast.level().getGameTime() - last.tick >= 40) {
                    notifyPassengers(ghast);
                }
            } else {
                LAST_STATUS.remove(ghast);
            }
        } else if (ghast.getAbsorptionAmount() > 0.0F) {
            ghast.setAbsorptionAmount(0.0F);
        }
    }

    private static void notifyPassengers(HappyGhast ghast) {
        if (ghast.getPassengers().isEmpty()) {
            LAST_STATUS.remove(ghast);
            return;
        }
        ItemStack harness = ghast.getItemBySlot(EquipmentSlot.BODY);
        int plating = Math.round(HappyGhastArmorHelper.getPlating(harness));
        int max = Math.round(HappyGhastArmorHelper.getMaxPlating(harness));
        long tick = ghast.level().getGameTime();
        Status last = LAST_STATUS.get(ghast);
        if (last != null && last.plating == plating && last.max == max && tick - last.tick < 40) {
            return;
        }
        Component status = Component.translatable("tooltip.jeg.harness_status", plating, max).withStyle(ChatFormatting.AQUA);
        for (var passenger : ghast.getPassengers()) {
            if (passenger instanceof ServerPlayer player) {
                player.sendSystemMessage(status, true);
                LAST_STATUS.put(ghast, new Status(plating, max, tick));
            }
        }
    }
}
