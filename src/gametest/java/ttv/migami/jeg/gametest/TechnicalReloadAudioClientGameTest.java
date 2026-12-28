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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * Verifies every armed Technical variant ({@code pickup_hmg}, {@code pickup_rocket}, {@code pickup_tow}) plays its
 * expected reload start and end sound events once per real reload with matching duration, and plays no reload sound
 * on empty trigger/reload without reserve ammo or when already full.
 */
public class TechnicalReloadAudioClientGameTest implements FabricClientGameTest {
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
                if (path.contains("reload") || path.equals("vehicle.type63.load") || path.startsWith("item.rocket_launcher.lid_")) {
                    long tick = net.minecraft.client.Minecraft.getInstance().level != null
                            ? net.minecraft.client.Minecraft.getInstance().level.getGameTime() : 0L;
                    this.heard.add(new Heard(tick, path));
                }
            };
            context.runOnClient(mc -> mc.getSoundManager().addListener(listener));
            try {
                this.verifyVariant(context, server, "pickup_hmg", ModEntities.PICKUP_HMG.get(), 2,
                        "rifle_ammo", 100, 80, "vehicle.a10.gun_reload_start", "vehicle.a10.gun_reload_end", failures);
                this.verifyVariant(context, server, "pickup_rocket", ModEntities.PICKUP_ROCKET.get(), 0,
                        "rocket_107mm_he", 12, 160, "vehicle.type63.load", "vehicle.type63.load", failures);
                this.verifyVariant(context, server, "pickup_tow", ModEntities.PICKUP_TOW.get(), 2,
                        "medium_anti_ground_missile", 4, 75, "item.rocket_launcher.lid_open", "item.rocket_launcher.lid_close", failures);
            } finally {
                context.runOnClient(mc -> mc.getSoundManager().removeListener(listener));
            }
        }
        if (failures.length() > 0) {
            LOGGER.error("[tech-reload] FAILED:\n{}", failures);
            throw new AssertionError(failures.toString());
        }
        LOGGER.info("[tech-reload] COMPLETE");
    }

    private void verifyVariant(ClientGameTestContext context, TestServerContext server, String name,
                               EntityType<? extends VehicleEntity> type, int seat, String ammoId, int ammoCount,
                               int expectedTicks, String expectedStart, String expectedEnd, StringBuilder failures) {
        server.runCommand("kill @e[type=!player]");
        server.runCommand("tp @a 0.5 " + G + " -6.5 0 0");
        context.waitTicks(10);

        int id = server.computeOnServer(s -> {
            VehicleEntity v = type.create(s.overworld(), EntitySpawnReason.COMMAND);
            v.snapTo(0.5D, G, 0.5D, 0.0F, 0.0F);
            v.addEnergy(v.maxVehicleEnergy());
            s.overworld().addFreshEntity(v);
            return v.getId();
        });
        context.waitTicks(10);

        server.runOnServer(s -> {
            VehicleEntity v = (VehicleEntity) s.overworld().getEntity(id);
            if (!s.getPlayerList().getPlayers().get(0).startRiding(v, true, true)) {
                throw new AssertionError(name + ": failed to board");
            }
        });
        context.waitTicks(8);
        for (int i = 0; i < seat; i++) {
            context.getInput().pressKey(options -> KeyBindings.VEHICLE_CHANGE_SEAT);
            context.waitTicks(6);
        }

        // 1. Empty trigger and reload press with no reserve ammo must play zero reload sounds.
        this.heard.clear();
        context.getInput().pressKey(options -> KeyBindings.RELOAD);
        context.getInput().holdKey(options -> options.keyAttack);
        context.waitTicks(8);
        context.getInput().releaseKey(options -> options.keyAttack);
        context.waitTicks(10);
        if (!this.heard.isEmpty()) {
            failures.append(name).append(": heard reload sound with empty hold: ").append(this.heard).append('\n');
        }

        // 2. Load reserve ammo so the real reload starts and completes; verify exact start/end events and timing.
        this.heard.clear();
        server.runOnServer(s -> {
            VehicleEntity v = (VehicleEntity) s.overworld().getEntity(id);
            var item = BuiltInRegistries.ITEM.getValue(Reference.id(ammoId));
            int remaining = ammoCount;
            int slot = 0;
            while (remaining > 0) {
                int stack = Math.min(remaining, item.getDefaultMaxStackSize());
                v.vehicleInventory().setItem(slot++, new ItemStack(item, stack));
                remaining -= stack;
            }
        });
        context.waitTicks(expectedTicks + 30);

        List<Heard> events;
        synchronized (this.heard) {
            events = new ArrayList<>(this.heard);
        }
        int loaded = server.computeOnServer(s -> {
            VehicleEntity v = (VehicleEntity) s.overworld().getEntity(id);
            return v.selectedVehicleWeaponAmmo(s.getPlayerList().getPlayers().get(0));
        });
        LOGGER.info("[tech-reload] {}: loaded={}, events={}", name, loaded, events);

        if (loaded <= 0) {
            failures.append(name).append(": weapon did not reload (loaded=").append(loaded).append(")\n");
        }
        if (events.size() != 2) {
            failures.append(name).append(": expected exactly 2 reload sound events (start+end), got ").append(events).append('\n');
        } else {
            Heard first = events.get(0);
            Heard second = events.get(1);
            if (!expectedStart.equals(first.path()) || !expectedEnd.equals(second.path())) {
                failures.append(name).append(": expected [").append(expectedStart).append(", ").append(expectedEnd)
                        .append("], got ").append(events).append('\n');
            }
            long delta = second.tick() - first.tick();
            if (Math.abs(delta - expectedTicks) > 20) {
                failures.append(name).append(": reload start->end delta ").append(delta)
                        .append(" ticks, expected ~").append(expectedTicks).append('\n');
            }
        }

        // 3. Pressing R while full must play zero reload sounds.
        this.heard.clear();
        context.getInput().pressKey(options -> KeyBindings.RELOAD);
        context.waitTicks(15);
        if (!this.heard.isEmpty()) {
            failures.append(name).append(": heard reload sound while already full: ").append(this.heard).append('\n');
        }

        server.runOnServer(s -> s.getPlayerList().getPlayers().get(0).stopRiding());
        context.waitTicks(5);
    }
}
