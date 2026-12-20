package ttv.migami.jeg.vehicle.client.overlay;

import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.vehicle.entity.Ac130Entity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.util.VehicleWeaponStats;

public final class Ac130WeaponStrip {
    private static final String[] CALIBRES = {"20mm", "40mm", "105mm"};
    private static final int SWITCH_MILLIS = 280;
    private static UUID previousVehicle;
    private static int previousSelection = -1;
    private static long switchTime;

    private Ac130WeaponStrip() {}

    static boolean isGunnerView(Minecraft mc, VehicleEntity vehicle) {
        return vehicle instanceof Ac130Entity && mc.player != null && mc.player.getVehicle() == vehicle
                && mc.getCameraEntity() == mc.player && (mc.options.getCameraType().isFirstPerson() || Ac130Sensor.zoomView(mc))
                && vehicle.canPassengerUseSelectedVehicleWeapon(mc.player);
    }

    static void renderFirstPerson(GuiGraphicsExtractor g, Minecraft mc, VehicleEntity vehicle, int width, int height) {
        var aim = Ac130Sensor.renderArc(g, mc, (Ac130Entity) vehicle, width, height);
        render(g, mc, vehicle, width, height, false, aim.outOfArc());
    }

    public static void renderSensor(GuiGraphicsExtractor g, Minecraft mc, VehicleEntity vehicle, int width, int height,
                                    boolean outOfArc) {
        if (isGunnerView(mc, vehicle)) {
            render(g, mc, vehicle, width, height, true, outOfArc);
        }
    }

    private static void render(GuiGraphicsExtractor g, Minecraft mc, VehicleEntity vehicle, int width, int height,
                               boolean sensor, boolean outOfArc) {
        var weapons = vehicle.vehicleData().defaults().weapons();
        Slot[] slots = new Slot[CALIBRES.length];
        int selected = vehicle.selectedVehicleWeaponIndex(mc.player);
        for (int i = 0; i < slots.length; i++) {
            int index = vehicle.vehicleWeaponIndexForDisplaySlot(mc.player, i);
            if (index < 0 || index >= weapons.size()) {
                slots[i] = new Slot(slotName(i), false, -1, 0, 0);
                continue;
            }
            var stats = VehicleWeaponStats.get(weapons.get(index).weaponId());
            int ticks = vehicle.vehicleWeaponSlotReloadTicks(index);
            slots[i] = new Slot(VehicleHudOverlay.weaponName(weapons.get(index).weaponId()),
                    index == selected, vehicle.vehicleWeaponSlotAmmo(index),
                    stats == null ? 0 : stats.magazineSize(),
                    ticks <= 0 || stats == null ? 0 : Math.max(0.001F, 1 - ticks / (float) Math.max(1, stats.reloadTime())));
        }
        long now = Util.getMillis();
        if (!vehicle.getUUID().equals(previousVehicle)) {
            previousVehicle = vehicle.getUUID();
            previousSelection = selected;
            switchTime = now - SWITCH_MILLIS;
        } else if (previousSelection != selected) {
            previousSelection = selected;
            switchTime = now;
        }
        float cue = 1 - Mth.clamp((now - switchTime) / (float) SWITCH_MILLIS, 0, 1);
        if (sensor) renderReadouts(g, mc, width, height, slots);
        else renderStrip(g, mc, width, height, slots, cue * cue);
        Ac130LockMarker.render(g, mc, vehicle, width, height, outOfArc, sensor);
    }

    private static void renderReadouts(GuiGraphicsExtractor g, Minecraft mc, int width, int height, Slot[] slots) {
        int bottom = height - Ac130Sensor.EDGE - 12;
        int right = width - Ac130Sensor.EDGE - 8;
        for (int i = 0; i < slots.length; i++) {
            Slot slot = slots[i];
            int x = right - (slots.length - 1 - i) * 60 - 46;
            int colour = slot.selected() ? Ac130Sensor.SELECTED : Ac130Sensor.INK;
            if (slot.selected()) {
                Ac130Sensor.shadowLine(g, x - 5, bottom - 11, x - 5, bottom + 4, colour);
            }
            Ac130Sensor.label(g, mc.font, slot.label().getString(), x, bottom - 11, colour);
            String count = slot.ammo() < 0 ? "—" : slot.ammo() + " / " + slot.capacity();
            Ac130Sensor.label(g, mc.font, count, x, bottom, colour);
            if (slot.reload() > 0) {
                Ac130LockMarker.ring(g, x + 41, bottom - 9, 4, Math.min(slot.reload(), 1F), Ac130Sensor.WARNING, 12);
            }
        }
    }

    private static void renderStrip(GuiGraphicsExtractor g, Minecraft mc, int width, int height,
                                    Slot[] slots, float cue) {
        var font = mc.font;
        int slotWidth = 56;
        for (int i = 0; i < slots.length; i++) {
            var key = HudKit.keyName(mc.options.keyHotbarSlots[i]);
            slotWidth = Math.max(slotWidth, 22 + HudKit.keyWidth(font, key)
                    + HudKit.width(font, slots[i].label()));
        }
        var previous = HudKit.keyName(KeyBindings.VEHICLE_PREVIOUS_WEAPON);
        var next = HudKit.keyName(KeyBindings.VEHICLE_SWITCH_WEAPON);
        int hintsWidth = HudKit.keyWidth(font, previous) + HudKit.keyWidth(font, next) + 28;
        int w = Math.max(hintsWidth + 8, slots.length * slotWidth + 12);
        int x = width - w - HudKit.MARGIN;
        int y = height - 49;
        HudKit.panel(g, x, y, w, 41);
        int start = x + (w - (slots.length * slotWidth + 4)) / 2;
        for (int i = 0; i < slots.length; i++) {
            int left = start + i * (slotWidth + 2);
            var slot = slots[i];
            if (slot.selected()) {
                HudKit.panel(g, left, y + 3, slotWidth, 21, HudKit.fade(HudKit.INFO, 0.19F + cue * 0.28F));
            }
            int tint = slot.selected() ? HudKit.INFO : HudKit.MUTED;
            int keyWidth = HudKit.keycap(g, font, HudKit.keyName(mc.options.keyHotbarSlots[i]), left + 3, y + 7, 1);
            HudKit.text(g, font, slot.label(), left + 5 + keyWidth, y + 7, slot.selected() ? HudKit.TEXT : tint);
            String count = slot.ammo() < 0 ? "—" : slot.ammo() + " / " + slot.capacity();
            HudKit.text(g, font, count, left + 4, y + 16, tint);
            if (slot.reload() > 0) {
                Ac130LockMarker.ring(g, left + slotWidth - 7, y + 16, 4, Math.min(slot.reload(), 1F), HudKit.WARN, 12);
            }
            HudKit.bar(g, left + 4, y + 23, slotWidth - 8, Mth.clamp(slot.ammo() / (float) Math.max(1, slot.capacity()), 0, 1), tint);
        }
        int hint = x + (w - hintsWidth) / 2;
        hint += HudKit.keycap(g, font, previous, hint, y + 31, 1) + 2;
        hint += HudKit.keycap(g, font, next, hint, y + 31, 1) + 3;
        HudKit.text(g, font, "SWITCH", hint, y + 31, HudKit.MUTED);
    }

    private static Component slotName(int slot) {
        return Component.translatable("item.jeg.vehicle_ac130_" + CALIBRES[slot]);
    }

    private record Slot(Component label, boolean selected, int ammo, int capacity, float reload) {}
}
