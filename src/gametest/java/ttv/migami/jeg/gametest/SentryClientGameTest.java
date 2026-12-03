package ttv.migami.jeg.gametest;

import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.vehicle.entity.SentryEntity;

/**
 * The perimeter sentry on automatic (design/sentry/BRIEF.md), what must not regress: at night, five zombies 20 to 30
 * blocks off come for the player standing behind it; it cuts them down before they arrive, and hurts neither the player
 * nor a villager standing off to the side, nor a truck parked behind the zombies in its line of fire. Its rounds spare
 * every vehicle but a monster's (the user, 2026-12-03: "sentry guns shouldn't hurt friendly or unmanned vehicles"): a
 * round of its own strikes a parked pickup and one with a villager aboard for nothing, and one crewed by a zombie for its
 * damage. It can't see through a vehicle (the user, 2026-12-03: "if there are zombies behind a car it can't see then it
 * shouldn't be pre-aiming"): a zombie behind a broadside LAV-25 and one just behind a pickup (where the line clears its
 * bed by a hand) are neither tracked nor fired on; once the vehicles are gone it kills both.
 */
public class SentryClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final int G = -60;
    private int sentryId = -1;

    @Override
    public void runTest(ClientGameTestContext context) {
        context.runOnClient(mc -> mc.options.renderDistance().set(12));
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            context.waitTicks(100);
            TestServerContext server = world.getServer();
            server.runCommand("gamemode survival @a");
            server.runCommand("difficulty normal");
            server.runCommand("time set midnight");
            server.runCommand("gamerule doDaylightCycle false");
            server.runCommand("gamerule doMobSpawning false");
            server.runCommand("effect give @a minecraft:resistance infinite 255 true");
            server.runCommand("tp @a 0.5 -60 -5.5 0 10");
            this.sentryId = server.computeOnServer(s -> {
                SentryEntity sentry = ModEntities.SENTRY.get().create(s.overworld(), EntitySpawnReason.COMMAND);
                sentry.snapTo(0.5D, G, 0.5D, 0.0F, 0.0F);
                sentry.addEnergy(sentry.maxVehicleEnergy());
                sentry.vehicleInventory().setItem(0, new ItemStack(ModItems.AMMO.get(Reference.id("rifle_ammo")).get(), 64));
                sentry.vehicleInventory().setItem(1, new ItemStack(ModItems.AMMO.get(Reference.id("rifle_ammo")).get(), 64));
                s.overworld().addFreshEntity(sentry);
                return sentry.getId();
            });
            context.waitTicks(10);
            server.runOnServer(s -> sentry(s).towKey(s.getPlayerList().getPlayers().get(0)));
            check(server.computeOnServer(s -> sentry(s).automatic()), "N must switch it to automatic");
            int villagerId = server.computeOnServer(s -> {
                var villager = EntityType.VILLAGER.create(s.overworld(), EntitySpawnReason.COMMAND);
                villager.snapTo(-9.5D, G, -3.5D, 0.0F, 0.0F);
                villager.setNoAi(true);
                s.overworld().addFreshEntity(villager);
                return villager.getId();
            });
            List<Integer> zombies = server.computeOnServer(s -> {
                List<Integer> ids = new ArrayList<>();
                double[][] at = {{-10, 22}, {-4, 27}, {2, 30}, {8, 25}, {13, 20}};
                for (double[] p : at) {
                    Zombie zombie = EntityType.ZOMBIE.create(s.overworld(), EntitySpawnReason.COMMAND);
                    zombie.snapTo(p[0] + 0.5D, G, p[1] + 0.5D, 180.0F, 0.0F);
                    zombie.setPersistenceRequired();
                    s.overworld().addFreshEntity(zombie);
                    zombie.setTarget(s.getPlayerList().getPlayers().get(0));
                    ids.add(zombie.getId());
                }
                return ids;
            });
            // A truck parked behind the middle zombie, where the bursts that miss it go.
            server.runCommand("summon jeg:pickup 2.5 -60 37.5 {Rotation:[90f,0f],Tags:[\"sentry_parked\"]}");
            context.waitTicks(5);
            float parked0 = server.computeOnServer(s -> tagged(s, "sentry_parked").vehicleHealth());
            float[] before = server.computeOnServer(s -> new float[]{s.getPlayerList().getPlayers().get(0).getHealth(),
                    ((LivingEntity) s.overworld().getEntity(villagerId)).getHealth()});
            int rounds0 = server.computeOnServer(s -> sentry(s).vehicleRifleAmmo());
            // On automatic it fires without using ammunition (since the HPJ-11 and sentry's automatic switch), so the
            // shots are counted as the player hears them.
            int heard0 = context.computeOnClient(mc -> ttv.migami.jeg.vehicle.client.audio.GunReportAudio.played());
            int alive = zombies.size();
            // A machine gun: nothing spools up (it played the minigun's wind-up on automatic: the user's review, 2026-11-19).
            float spun = 0.0F;
            for (int tick = 0; tick < 400 && alive > 0; tick++) {
                context.waitTick();
                spun = Math.max(spun, context.computeOnClient(mc -> mc.level.getEntity(this.sentryId) instanceof ttv.migami.jeg.vehicle.entity.base.VehicleEntity v
                        ? v.rotaryGunSpin() : 0.0F));
                if (tick == 40) {
                    context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
                    context.takeScreenshot("sentry_engaging");
                }
                alive = server.computeOnServer(s -> (int) zombies.stream().filter(id -> s.overworld().getEntity(id) instanceof LivingEntity z && z.isAlive()).count());
            }
            float[] after = server.computeOnServer(s -> new float[]{s.getPlayerList().getPlayers().get(0).getHealth(),
                    s.overworld().getEntity(villagerId) instanceof LivingEntity v ? v.getHealth() : 0.0F});
            int rounds1 = server.computeOnServer(s -> sentry(s).vehicleRifleAmmo());
            int heard = context.computeOnClient(mc -> ttv.migami.jeg.vehicle.client.audio.GunReportAudio.played()) - heard0;
            double nearest = server.computeOnServer(s -> zombies.stream().map(s.overworld()::getEntity)
                    .filter(e -> e != null).mapToDouble(e -> e.distanceTo(sentry(s))).min().orElse(-1.0D));
            LOGGER.info("[sentry] zombies left {}; shots heard {} (ammunition used {}); player {} -> {}; villager {} -> {}; nearest corpse {} blocks",
                    alive, heard, rounds0 - rounds1, before[0], after[0], before[1], after[1], nearest);
            check(alive == 0, "it must cut the zombies down, " + alive + " left");
            check(heard > 0, "it must fire");
            LOGGER.info("[sentry] rotary spin while engaging {}", spun);
            check(spun == 0.0F, "a machine gun must not spool up like a minigun: spin " + spun);
            check(after[0] >= before[0], "the player must not be hurt");
            check(after[1] >= before[1], "the villager must not be hurt");
            float parked1 = server.computeOnServer(s -> tagged(s, "sentry_parked").vehicleHealth());
            LOGGER.info("[sentry] truck parked behind the zombies {} -> {}", parked0, parked1);
            check(parked1 >= parked0, "the truck parked behind the zombies must not be hurt");
            this.sparesVehicles(context, server);
            this.hiddenBehindVehicles(context, server);
            LOGGER.info("[sentry] COMPLETE");
        } catch (Throwable failure) {
            LOGGER.error("[sentry] FAILED: {}", failure.getMessage());
            throw failure;
        }
    }

    /** A round of the sentry's own against three pickups: parked, a villager aboard, a zombie alone aboard. */
    private void sparesVehicles(ClientGameTestContext context, TestServerContext server) {
        String[] tags = {"spare_parked", "spare_villager", "spare_zombie"};
        for (int i = 0; i < tags.length; i++) {
            server.runCommand("summon jeg:pickup " + (-40.5D - i * 8.0D) + " -60 -20.5 {Tags:[\"" + tags[i] + "\"]}");
        }
        context.waitTicks(5);
        server.runOnServer(s -> {
            var villager = EntityType.VILLAGER.create(s.overworld(), EntitySpawnReason.COMMAND);
            villager.snapTo(tagged(s, "spare_villager").position());
            villager.setNoAi(true);
            s.overworld().addFreshEntity(villager);
            villager.startRiding(tagged(s, "spare_villager"), true, false);
            Zombie zombie = EntityType.ZOMBIE.create(s.overworld(), EntitySpawnReason.COMMAND);
            zombie.snapTo(tagged(s, "spare_zombie").position());
            zombie.setNoAi(true);
            zombie.setPersistenceRequired();
            s.overworld().addFreshEntity(zombie);
            zombie.startRiding(tagged(s, "spare_zombie"), true, false);
        });
        context.waitTicks(5);
        float[] lost = server.computeOnServer(s -> {
            float[] out = new float[tags.length];
            for (int i = 0; i < tags.length; i++) {
                var vehicle = tagged(s, tags[i]);
                var round = new ttv.migami.jeg.entity.BulletEntity(ModEntities.BULLET.get(), s.overworld());
                round.setSparesFriendlyVehicles();
                float health = vehicle.vehicleHealth();
                vehicle.hurtServer(s.overworld(), s.overworld().damageSources().thrown(round, sentry(s)), 20.0F);
                out[i] = health - vehicle.vehicleHealth();
            }
            return out;
        });
        boolean crewed = server.computeOnServer(s -> tagged(s, "spare_villager").getPassengers().size() == 1
                && tagged(s, "spare_zombie").getPassengers().size() == 1);
        LOGGER.info("[sentry] a sentry round of 20: parked pickup lost {}, with a villager aboard {}, a zombie's {} (riders seated {})",
                lost[0], lost[1], lost[2], crewed);
        check(crewed, "the villager and the zombie must be aboard their pickups");
        check(lost[0] == 0.0F, "a sentry round must not hurt a parked vehicle, lost " + lost[0]);
        check(lost[1] == 0.0F, "a sentry round must not hurt a vehicle with a villager aboard, lost " + lost[1]);
        check(lost[2] > 0.0F, "a sentry round must still hurt a vehicle crewed by a zombie");
    }

    /** A zombie behind a broadside LAV-25 and one behind a pickup: unseen, so neither tracked nor shot until they're gone. */
    private void hiddenBehindVehicles(ClientGameTestContext context, TestServerContext server) {
        server.runCommand("summon jeg:lav25 0.5 -60 14.5 {Rotation:[90f,0f],Tags:[\"hide_lav\"]}");
        server.runCommand("summon jeg:pickup -9.5 -60 17.5 {Rotation:[90f,0f],Tags:[\"hide_pickup\"]}");
        context.waitTicks(5);
        int[] hidden = server.computeOnServer(s -> {
            double[][] at = {{0.5D, 20.5D}, {-12.5D, 21.5D}};
            int[] ids = new int[at.length];
            for (int i = 0; i < at.length; i++) {
                Zombie zombie = EntityType.ZOMBIE.create(s.overworld(), EntitySpawnReason.COMMAND);
                zombie.snapTo(at[i][0], G, at[i][1], 180.0F, 0.0F);
                zombie.setNoAi(true);
                zombie.setPersistenceRequired();
                s.overworld().addFreshEntity(zombie);
                ids[i] = zombie.getId();
            }
            return ids;
        });
        int heard0 = context.computeOnClient(mc -> ttv.migami.jeg.vehicle.client.audio.GunReportAudio.played());
        int trackedTicks = 0;
        for (int tick = 0; tick < 100; tick++) {
            context.waitTick();
            boolean tracking = server.computeOnServer(s -> {
                var tracked = sentry(s).tracked();
                return tracked != null && (tracked.getId() == hidden[0] || tracked.getId() == hidden[1]);
            });
            if (tracking) {
                trackedTicks++;
            }
            if (tick == 60) {
                context.takeScreenshot("sentry_hidden_behind_vehicles");
            }
        }
        int heard = context.computeOnClient(mc -> ttv.migami.jeg.vehicle.client.audio.GunReportAudio.played()) - heard0;
        float[] health = server.computeOnServer(s -> new float[]{
                s.overworld().getEntity(hidden[0]) instanceof LivingEntity z ? z.getHealth() : 0.0F,
                s.overworld().getEntity(hidden[1]) instanceof LivingEntity z ? z.getHealth() : 0.0F});
        LOGGER.info("[sentry] zombies behind a LAV-25 and a pickup: tracked {} of 100 ticks, shots heard {}, health {} and {}",
                trackedTicks, heard, health[0], health[1]);
        check(trackedTicks == 0, "it must not track a zombie hidden behind a vehicle, tracked " + trackedTicks + " ticks");
        check(heard == 0, "it must not fire at a zombie hidden behind a vehicle, " + heard + " shots");
        check(health[0] > 0.0F && health[1] > 0.0F, "the hidden zombies must be unhurt");
        // Driven off (removed, not wrecked: a wreck would hide them as well).
        server.runOnServer(s -> {
            tagged(s, "hide_lav").discard();
            tagged(s, "hide_pickup").discard();
        });
        int alive = 2;
        for (int tick = 0; tick < 300 && alive > 0; tick++) {
            context.waitTick();
            alive = server.computeOnServer(s -> (int) java.util.Arrays.stream(hidden)
                    .filter(id -> s.overworld().getEntity(id) instanceof LivingEntity z && z.isAlive()).count());
        }
        LOGGER.info("[sentry] with the vehicles gone, hidden zombies left {}", alive);
        check(alive == 0, "with the vehicles gone it must kill the zombies they hid, " + alive + " left");
    }

    private static ttv.migami.jeg.vehicle.entity.base.VehicleEntity tagged(MinecraftServer server, String tag) {
        for (var entity : server.overworld().getAllEntities()) {
            if (entity instanceof ttv.migami.jeg.vehicle.entity.base.VehicleEntity vehicle && entity.entityTags().contains(tag)) {
                return vehicle;
            }
        }
        throw new AssertionError("no vehicle tagged " + tag);
    }

    private SentryEntity sentry(MinecraftServer server) {
        if (server.overworld().getEntity(this.sentryId) instanceof SentryEntity sentry) {
            return sentry;
        }
        throw new AssertionError("the sentry is gone");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
