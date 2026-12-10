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
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.client.KeyBindings;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * The BL-132's reports are the Mk42's made heavier (the user, 2026-12-08; design/bl132/prepare_audio.py), and the Mk42
 * keeps its own. Each gun's fire, fire_distant and fire_interior events resolve only to its own files, present in the
 * loaded resources. The BL-132 gunner's four-round salvo plays four crew reports, all still playing a second after the
 * last round (no cut-off under the salvo), and the Mk42 gunner's round plays the Mk42's crew report. Nothing else is
 * heard from the trigger (the BL-132's fast fire once looped a crossbow click, 2026-12-09), and each earlier round of
 * the salvo is ducked under the last (GunReportAudio).
 */
public class Bl132GunSoundClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final int G = 300;
    private final List<SoundInstance> heard = new ArrayList<>();
    private final SoundEventListener listener = (sound, events, range) -> {
        boolean gunReport = sound.getIdentifier().getNamespace().equals(Reference.MOD_ID) && sound.getIdentifier().getPath().contains(".fire");
        boolean stray = sound.getSource() == net.minecraft.sounds.SoundSource.PLAYERS
                && !(sound.getIdentifier().getNamespace().equals(Reference.MOD_ID)
                        && (sound.getIdentifier().getPath().endsWith(".load") || sound.getIdentifier().getPath().startsWith("vehicle.movement.")));
        if (gunReport || stray) {
            this.heard.add(sound);
        }
    };

    @Override
    public void runTest(ClientGameTestContext context) {
        StringBuilder failures = new StringBuilder();
        try (TestSingleplayerContext world = context.worldBuilder().setUseConsistentSettings(false).create()) {
            context.waitTicks(100);
            TestServerContext server = world.getServer();
            server.runCommand("gamemode survival @a");
            server.runCommand("time set noon");
            server.runCommand("effect give @a minecraft:resistance infinite 255 true");
            server.runCommand("forceload add -32 -32 32 32");
            context.waitTicks(40);
            server.runCommand("fill -24 " + (G - 1) + " -24 24 " + (G - 1) + " 24 minecraft:stone");
            server.runCommand("tp @a 0.5 " + G + " -12.5 0 0");
            context.waitTicks(40);
            for (String gun : new String[] {"bl132", "mk42"}) {
                context.runOnClient(mc -> {
                    for (String layer : new String[] {"fire", "fire_distant", "fire_interior"}) {
                        WeighedSoundEvents events = mc.getSoundManager().getSoundEvent(Reference.id("vehicle." + gun + "." + layer));
                        if (events == null) {
                            failures.append("vehicle.").append(gun).append('.').append(layer).append(" has no sounds\n");
                            continue;
                        }
                        for (int i = 0; i < 64; i++) {
                            var sound = events.getSound(net.minecraft.util.RandomSource.create(i));
                            String path = sound.getLocation().getPath();
                            boolean loaded = mc.getResourceManager().getResource(sound.getPath()).isPresent();
                            if (!path.startsWith("vehicle/" + gun + "/" + layer) || !loaded) {
                                failures.append("vehicle.").append(gun).append('.').append(layer).append(" -> ").append(sound.getLocation())
                                        .append(loaded ? "" : " (not loaded)").append('\n');
                                break;
                            }
                        }
                    }
                });
            }
            this.fire(context, server, ModEntities.BL132.get(), "bl132", 4, 40, failures);
            this.fire(context, server, ModEntities.MK42.get(), "mk42", 1, 10, failures);
        }
        if (failures.length() > 0) {
            LOGGER.error("[bl132-gun-sound] FAILED: {}", failures);
            throw new AssertionError(failures.toString());
        }
        LOGGER.info("[bl132-gun-sound] COMPLETE");
    }

    private void fire(ClientGameTestContext context, TestServerContext server, EntityType<? extends Entity> type, String gun,
                      int rounds, int holdTicks, StringBuilder failures) {
        int id = server.computeOnServer(s -> {
            s.getPlayerList().getPlayers().get(0).stopRiding();
            Entity entity = type.create(s.overworld(), EntitySpawnReason.COMMAND);
            entity.snapTo(0.5D, G, 0.5D, 0.0F, 0.0F);
            ((VehicleEntity) entity).vehicleInventory().setItem(0, new ItemStack(ModItems.SHELL_5IN_HE.get(), 16));
            s.overworld().addFreshEntity(entity);
            return entity.getId();
        });
        context.waitTicks(10);
        server.runOnServer(s -> {
            if (!s.getPlayerList().getPlayers().get(0).startRiding(s.overworld().getEntity(id), true, true)) {
                throw new AssertionError("the gunner must man the " + gun);
            }
        });
        context.waitTicks(10);
        context.runOnClient(mc -> {
            mc.player.setYRot(0.0F);
            mc.player.setXRot(-10.0F);
        });
        context.getInput().pressKey(options -> KeyBindings.RELOAD);
        context.waitTicks(140);
        context.runOnClient(mc -> {
            this.heard.clear();
            mc.getSoundManager().addListener(this.listener);
        });
        context.getInput().holdKey(options -> options.keyAttack);
        context.waitTicks(holdTicks);
        context.getInput().releaseKey(options -> options.keyAttack);
        context.waitTicks(20);
        List<String> wrong = new ArrayList<>();
        List<Float> volumes = new ArrayList<>();
        int[] counts = context.computeOnClient(mc -> {
            mc.getSoundManager().removeListener(this.listener);
            int crew = 0;
            int playing = 0;
            for (SoundInstance sound : this.heard) {
                String event = sound.getIdentifier().toString();
                if (!event.equals("jeg:vehicle." + gun + ".fire_interior")) {
                    wrong.add(event);
                    continue;
                }
                crew++;
                volumes.add(sound.getVolume());
                if (!sound.getSound().getLocation().getPath().startsWith("vehicle/" + gun + "/fire_interior")) {
                    wrong.add(event + " -> " + sound.getSound().getLocation());
                }
                if (mc.getSoundManager().isActive(sound)) {
                    playing++;
                }
            }
            return new int[] {crew, playing};
        });
        LOGGER.info(String.format(Locale.ROOT, "[bl132-gun-sound] %s: %d crew reports, %d still playing a second after the trigger, volumes %s, other: %s",
                gun, counts[0], counts[1], volumes, wrong));
        for (int i = 0; i < volumes.size(); i++) {
            boolean last = i == volumes.size() - 1;
            if (last ? volumes.get(i) < 0.99F : volumes.get(i) > 0.4F) {
                failures.append(String.format(Locale.ROOT, "%s: crew report %d at volume %.3f (earlier rounds ducked, the last in front)%n",
                        gun, i + 1, volumes.get(i)));
            }
        }
        if (counts[0] != rounds) {
            failures.append(String.format(Locale.ROOT, "%s: %d crew reports, expected %d%n", gun, counts[0], rounds));
        }
        if (counts[1] < counts[0]) {
            failures.append(String.format(Locale.ROOT, "%s: only %d of %d crew reports still playing through the tail%n", gun, counts[1], counts[0]));
        }
        if (!wrong.isEmpty()) {
            failures.append(gun).append(": unexpected sounds for the gunner ").append(wrong).append('\n');
        }
        server.runOnServer(s -> {
            s.getPlayerList().getPlayers().get(0).stopRiding();
            s.overworld().getEntity(id).discard();
        });
        context.waitTicks(5);
    }
}
