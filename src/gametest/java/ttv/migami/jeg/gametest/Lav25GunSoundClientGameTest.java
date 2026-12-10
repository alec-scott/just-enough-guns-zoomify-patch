package ttv.migami.jeg.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * The LAV-25 crew hears its M242 and M240 through their own full-band interior reports (the user, 2026-12-08: "the
 * lav-25 gun sounds muffled"; design/lav25/prepare_audio.py). The crew holds fire for a burst on each gun; fails unless
 * every shot plays the gun's fire_interior event, resolved to that gun's own file in the loaded resources, and is still
 * playing a tick later, and the crew hears no outdoor layer of its own gun.
 */
public class Lav25GunSoundClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final int G = 300;
    private final List<SoundInstance> heard = new ArrayList<>();
    private final SoundEventListener listener = (sound, events, range) -> {
        if (sound.getIdentifier().getNamespace().equals(Reference.MOD_ID) && sound.getIdentifier().getPath().startsWith("vehicle.gun.")) {
            this.heard.add(sound);
        }
    };
    private int vehicleId = -1;

    @Override
    public void runTest(ClientGameTestContext context) {
        StringBuilder failures = new StringBuilder();
        try (TestSingleplayerContext world = context.worldBuilder().setUseConsistentSettings(false).create()) {
            context.waitTicks(100);
            TestServerContext server = world.getServer();
            server.runCommand("gamemode survival @a");
            server.runCommand("time set noon");
            server.runCommand("effect give @a minecraft:resistance infinite 255 true");
            server.runCommand("forceload add -16 -16 16 16");
            context.waitTicks(40);
            server.runCommand("fill -12 " + (G - 1) + " -16 12 " + (G - 1) + " 16 minecraft:stone");
            server.runCommand("tp @a 0.5 " + G + " -6.5 0 0");
            context.waitTicks(40);
            this.vehicleId = server.computeOnServer(s -> {
                VehicleEntity vehicle = ModEntities.LAV25.get().create(s.overworld(), EntitySpawnReason.COMMAND);
                vehicle.snapTo(0.5D, G, 0.5D, 0.0F, 0.0F);
                vehicle.addEnergy(vehicle.maxVehicleEnergy());
                vehicle.vehicleInventory().setItem(0, new ItemStack(ModItems.AMMO.get(Reference.id("autocannon_shell")).get(), 64));
                vehicle.vehicleInventory().setItem(1, new ItemStack(ModItems.AMMO.get(Reference.id("rifle_ammo")).get(), 64));
                s.overworld().addFreshEntity(vehicle);
                return vehicle.getId();
            });
            context.waitTicks(10);
            server.runOnServer(s -> {
                if (!s.getPlayerList().getPlayers().get(0).startRiding(s.overworld().getEntity(this.vehicleId), true, true)) {
                    throw new AssertionError("the crew must board");
                }
            });
            context.waitTicks(10);
            context.runOnClient(mc -> mc.getSoundManager().addListener(this.listener));
            this.burst(context, "25mm", 40, 3, failures);
            context.getInput().pressKey(options -> KeyBindings.VEHICLE_SWITCH_WEAPON);
            context.waitTicks(5);
            context.getInput().pressKey(options -> KeyBindings.VEHICLE_SWITCH_WEAPON);
            context.waitTicks(5);
            this.burst(context, "m240", 30, 5, failures);
            context.runOnClient(mc -> mc.getSoundManager().removeListener(this.listener));
        }
        if (failures.length() > 0) {
            LOGGER.error("[lav25-gun-sound] FAILED: {}", failures);
            throw new AssertionError(failures.toString());
        }
        LOGGER.info("[lav25-gun-sound] COMPLETE");
    }

    private void burst(ClientGameTestContext context, String gun, int ticks, int minimum, StringBuilder failures) {
        context.getInput().pressKey(options -> KeyBindings.RELOAD);
        context.waitTicks(200);
        context.runOnClient(mc -> {
            mc.player.setYRot(0.0F);
            mc.player.setXRot(0.0F);
        });
        context.runOnClient(mc -> this.heard.clear());
        Identifier interior = Reference.id("vehicle.gun." + gun + ".fire_interior");
        Identifier file = Reference.id("vehicle/gun/" + gun + "/fire_interior");
        int shots = 0;
        int playing = 0;
        List<String> wrong = new ArrayList<>();
        int reportsBefore = context.computeOnClient(mc -> ttv.migami.jeg.vehicle.client.audio.GunReportAudio.played());
        context.getInput().holdKey(options -> options.keyAttack);
        int seen = 0;
        for (int tick = 0; tick < ticks; tick++) {
            context.waitTick();
            int from = seen;
            List<SoundInstance> fresh = context.computeOnClient(mc -> new ArrayList<SoundInstance>(this.heard.subList(from, this.heard.size())));
            seen += fresh.size();
            for (SoundInstance sound : fresh) {
                if (!sound.getIdentifier().equals(interior)) {
                    wrong.add(sound.getIdentifier().toString());
                    continue;
                }
                shots++;
                Identifier location = sound.getSound().getLocation();
                Identifier path = sound.getSound().getPath();
                boolean loaded = context.computeOnClient(mc -> mc.getResourceManager().getResource(path).isPresent());
                if (!location.equals(file) || !loaded) {
                    wrong.add(interior + " -> " + location + (loaded ? "" : " (not in the loaded resources)"));
                }
                if (context.computeOnClient(mc -> mc.getSoundManager().isActive(sound))) {
                    playing++;
                }
            }
        }
        int reports = context.computeOnClient(mc -> ttv.migami.jeg.vehicle.client.audio.GunReportAudio.played()) - reportsBefore;
        context.getInput().releaseKey(options -> options.keyAttack);
        context.waitTicks(20);
        LOGGER.info(String.format(Locale.ROOT, "[lav25-gun-sound] %s: %d crew reports of %d reports, %d still playing a tick on, other: %s",
                gun, shots, reports, playing, wrong));
        if (shots < reports) {
            failures.append(String.format(Locale.ROOT, "%s: the crew heard %d of %d reports%n", gun, shots, reports));
        }
        if (shots < minimum) {
            failures.append(String.format(Locale.ROOT, "%s: %d crew reports in a %d-tick burst, expected at least %d%n", gun, shots, ticks, minimum));
        }
        if (playing < shots) {
            failures.append(String.format(Locale.ROOT, "%s: only %d of %d crew reports were playing a tick later%n", gun, playing, shots));
        }
        if (!wrong.isEmpty()) {
            failures.append(gun).append(": unexpected gun sounds for the crew ").append(wrong).append('\n');
        }
    }
}
