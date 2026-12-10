package ttv.migami.jeg.gametest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Verifies all three LAV-25 weapon slots ({@code vehicle_25mm_cannon}, {@code vehicle_25mm_cannon_he},
 * {@code vehicle_m240_machine_gun}): real reload start/end sound events with no empty-hold or full-mag false sounds,
 * and distinct crew firing report events ({@code vehicle.gun.25mm.fire_interior},
 * {@code vehicle.gun.25mm_he.fire_interior}, {@code vehicle.gun.m240.fire_interior}).
 */
public class Lav25WeaponAudioClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final int G = -60;

    private record Heard(long tick, String path) {}

    private final List<Heard> heard = Collections.synchronizedList(new ArrayList<>());

    @Override
    public void runTest(ClientGameTestContext context) {
        context.runOnClient(mc -> mc.options.renderDistance().set(8));
        StringBuilder failures = new StringBuilder();
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            context.waitTicks(80);
            TestServerContext server = world.getServer();
            server.runCommand("gamemode survival @a");
            server.runCommand("time set noon");
            server.runCommand("gamerule show_advancement_messages false");
            server.runCommand("effect give @a minecraft:resistance infinite 255 true");
            server.runCommand("tp @a 0.5 " + G + " -6.5 0 0");
            context.waitTicks(10);

            SoundEventListener listener = (sound, events, range) -> {
                String path = sound.getIdentifier().getPath();
                if (path.contains("reload") || path.startsWith("vehicle.gun.25mm") || path.startsWith("vehicle.gun.m240")) {
                    long tick = net.minecraft.client.Minecraft.getInstance().level != null
                            ? net.minecraft.client.Minecraft.getInstance().level.getGameTime() : 0L;
                    this.heard.add(new Heard(tick, path));
                }
            };
            context.runOnClient(mc -> mc.getSoundManager().addListener(listener));
            try {
                // Slot 0 (25mm AP) from seat 0 (driver operating turret), Slot 1 (25mm HE-I) and Slot 2 (7.62 M240) from seat 1 (gunner).
                this.verifySlot(context, server, "25mm_ap", 0, 0, "autocannon_shell", 32,
                        "vehicle.a10.gun_reload_start", "vehicle.a10.gun_reload_end", "vehicle.gun.25mm.fire_interior", failures);
                this.verifySlot(context, server, "25mm_he", 1, 1, "autocannon_shell", 32,
                        "vehicle.a10.gun_reload_start", "vehicle.a10.gun_reload_end", "vehicle.gun.25mm_he.fire_interior", failures);
                this.verifySlot(context, server, "m240_coax", 1, 2, "rifle_ammo", 64,
                        "item.combat_rifle.reload_magazine_out", "item.combat_rifle.reload_magazine_in", "vehicle.gun.m240.fire_interior", failures);
            } finally {
                context.runOnClient(mc -> mc.getSoundManager().removeListener(listener));
            }
        }
        if (failures.length() > 0) {
            LOGGER.error("[lav25-audio] FAILED:\n{}", failures);
            throw new AssertionError(failures.toString());
        }
        LOGGER.info("[lav25-audio] COMPLETE");
    }

    private void verifySlot(ClientGameTestContext context, TestServerContext server, String label, int seat, int switches,
                            String ammoId, int ammoCount, String expectedStart, String expectedEnd, String expectedFire,
                            StringBuilder failures) {
        server.runCommand("kill @e[type=!player]");
        server.runCommand("tp @a 0.5 " + G + " -6.5 0 0");
        context.waitTicks(10);

        int id = server.computeOnServer(s -> {
            VehicleEntity v = ModEntities.LAV25.get().create(s.overworld(), EntitySpawnReason.COMMAND);
            v.snapTo(0.5D, G, 0.5D, 0.0F, 0.0F);
            v.addEnergy(v.maxVehicleEnergy());
            s.overworld().addFreshEntity(v);
            return v.getId();
        });
        context.waitTicks(10);

        server.runOnServer(s -> {
            VehicleEntity v = (VehicleEntity) s.overworld().getEntity(id);
            if (!s.getPlayerList().getPlayers().get(0).startRiding(v, true, true)) {
                throw new AssertionError(label + ": failed to board LAV-25");
            }
        });
        context.waitTicks(8);
        for (int i = 0; i < seat; i++) {
            context.getInput().pressKey(options -> KeyBindings.VEHICLE_CHANGE_SEAT);
            context.waitTicks(6);
        }
        for (int i = 0; i < switches; i++) {
            context.getInput().pressKey(options -> KeyBindings.VEHICLE_SWITCH_WEAPON);
            context.waitTicks(5);
        }

        // 1. Empty hold negative check: pressing R and trigger must produce zero reload or fire sounds.
        this.heard.clear();
        context.getInput().pressKey(options -> KeyBindings.RELOAD);
        context.getInput().holdKey(options -> options.keyAttack);
        context.waitTicks(6);
        context.getInput().releaseKey(options -> options.keyAttack);
        context.waitTicks(10);
        if (!this.heard.isEmpty()) {
            failures.append(label).append(": heard sound with empty hold: ").append(this.heard).append('\n');
        }

        // 2. Load ammo into hold and wait for reload to complete.
        this.heard.clear();
        server.runOnServer(s -> {
            VehicleEntity v = (VehicleEntity) s.overworld().getEntity(id);
            var item = BuiltInRegistries.ITEM.getValue(Reference.id(ammoId));
            v.vehicleInventory().setItem(0, new ItemStack(item, ammoCount));
        });
        context.waitTicks(100);

        List<Heard> reloadEvents;
        synchronized (this.heard) {
            reloadEvents = new ArrayList<>(this.heard);
        }
        int loaded = server.computeOnServer(s -> {
            VehicleEntity v = (VehicleEntity) s.overworld().getEntity(id);
            return v.selectedVehicleWeaponAmmo(s.getPlayerList().getPlayers().get(0));
        });
        LOGGER.info("[lav25-audio] {} (seat={}): loaded={}, reloadEvents={}", label, seat, loaded, reloadEvents);
        if (loaded <= 0) {
            failures.append(label).append(": did not reload (loaded=").append(loaded).append(")\n");
        }
        long startCount = reloadEvents.stream().filter(h -> expectedStart.equals(h.path())).count();
        long endCount = reloadEvents.stream().filter(h -> expectedEnd.equals(h.path())).count();
        if (startCount != 1 || endCount != 1) {
            failures.append(label).append(": expected exactly 1 start & 1 end (").append(expectedStart)
                    .append(" & ").append(expectedEnd).append("), got ").append(reloadEvents).append("\n");
        }

        // 3. Pressing R while full must produce zero additional reload sounds.
        this.heard.clear();
        context.getInput().pressKey(options -> KeyBindings.RELOAD);
        context.waitTicks(12);
        if (!this.heard.isEmpty()) {
            failures.append(label).append(": heard reload sound while full: ").append(this.heard).append('\n');
        }

        // 4. Fire a short burst and verify the exact crew firing report event is heard.
        this.heard.clear();
        context.runOnClient(mc -> {
            mc.player.setYRot(0.0F);
            mc.player.setXRot(0.0F);
        });
        context.getInput().holdKey(options -> options.keyAttack);
        context.waitTicks(14);
        context.getInput().releaseKey(options -> options.keyAttack);
        context.waitTicks(8);

        List<Heard> fireEvents;
        synchronized (this.heard) {
            fireEvents = new ArrayList<>(this.heard);
        }
        long fireCount = fireEvents.stream().filter(h -> expectedFire.equals(h.path())).count();
        LOGGER.info("[lav25-audio] {} fireEvents={} (matched {}={})", label, fireEvents, expectedFire, fireCount);
        if (fireCount < 1) {
            failures.append(label).append(": did not hear ").append(expectedFire).append(", got ").append(fireEvents).append('\n');
        }

        server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).stopRiding());
        context.waitTicks(5);
    }
}
