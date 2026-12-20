package ttv.migami.jeg.gametest;

import java.lang.reflect.Method;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.vehicle.data.VehicleDataManager;
import ttv.migami.jeg.vehicle.entity.MortarEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.util.VehicleWeaponStats;

public final class PartCooldownClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            world.getServer().runOnServer(server -> {
                try {
                    verify(server.overworld());
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError("Could not exercise vehicle cooldowns", e);
                }
            });
        }
    }

    private static void verify(ServerLevel level) throws ReflectiveOperationException {
        Method set = VehicleEntity.class.getDeclaredMethod("setWeaponFireCooldown", int.class, int.class, int.class);
        Method get = VehicleEntity.class.getDeclaredMethod("weaponFireCooldown", int.class, int.class);
        set.setAccessible(true);
        get.setAccessible(true);
        int checked = 0;
        boolean launcherChecked = false;
        for (var entry : VehicleDataManager.all().entrySet()) {
            if (entry.getValue().defaults().weapons().isEmpty()) continue;
            String id = entry.getKey().getPath();
            var vehicle = PartDamageFamilyTest.spawn(level, id, 0);
            try {
                var weapons = vehicle.vehicleData().defaults().weapons();
                for (int slot = 0; slot < weapons.size(); slot++) {
                    checkSlot(set, get, vehicle, slot, 1F);
                    checked++;
                }
                if (id.equals("lavad")) {
                    if (!weapons.get(0).weaponId().equals(Reference.id("vehicle_gau12_cannon"))
                            || !weapons.get(1).weaponId().equals(Reference.id("vehicle_fim92_missile"))) {
                        throw new AssertionError("Unexpected LAV-AD slot layout");
                    }
                    PartDamageFamilyTest.breakPart(level, vehicle, id, "launcher");
                    checkSlot(set, get, vehicle, 0, 1F);
                    checkSlot(set, get, vehicle, 1, 0.65F);
                    launcherChecked = true;
                }
            } finally {
                vehicle.discard();
            }
        }
        if (!launcherChecked) throw new AssertionError("Missing LAV-AD profile");

        Method fire = MortarEntity.class.getDeclaredMethod("fire", ServerLevel.class);
        fire.setAccessible(true);
        for (int expected : new int[] {60, 120}) {
            var mortar = (MortarEntity) PartDamageFamilyTest.spawn(level, "mortar", expected);
            try {
                if (expected == 120) PartDamageFamilyTest.breakPart(level, mortar, "mortar", "tube");
                fire.invoke(mortar, level);
                if (mortar.readyInTicks() != expected) {
                    throw new AssertionError("Mortar expected " + expected + " ticks, got " + mortar.readyInTicks());
                }
            } finally {
                mortar.discard();
            }
        }
        LoggerFactory.getLogger("jeg-gametest").info("PartCooldown COMPLETE intact slots={} player+AI, LAV-AD isolated, mortar 60/120", checked);
    }

    private static void checkSlot(Method set, Method get, VehicleEntity vehicle, int slot, float rate)
            throws ReflectiveOperationException {
        var weapon = vehicle.vehicleData().defaults().weapons().get(slot);
        var stats = VehicleWeaponStats.get(weapon.weaponId());
        if (stats == null) throw new AssertionError("Missing stats for " + weapon.weaponId());
        int delay = stats.fireDelay();
        int expected = Math.max(1, rate == 1F ? delay : Math.round(delay / rate));
        for (int seat : new int[] {-1, 0}) {
            set.invoke(vehicle, slot, seat, delay);
            int actual = (int) get.invoke(vehicle, slot, seat);
            if (actual != expected) {
                throw new AssertionError(weapon.weaponId() + " slot " + slot + " seat " + seat
                        + " expected " + expected + " ticks, got " + actual);
            }
        }
    }
}
