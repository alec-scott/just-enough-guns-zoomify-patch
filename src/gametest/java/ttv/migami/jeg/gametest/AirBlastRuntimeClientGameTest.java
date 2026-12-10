package ttv.migami.jeg.gametest;

import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.client.render.MissileBlastRenderer;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.Bl132Entity;
import ttv.migami.jeg.vehicle.entity.Mk42Entity;
import ttv.migami.jeg.vehicle.projectile.ShellEntity;
import ttv.migami.jeg.vehicle.projectile.VehicleMissileEntity;
import ttv.migami.jeg.vehicle.util.VehicleWeaponStats;

/**
 * The air blast's runtime scope with the fallback rim and band forced on (/jegblast shells on): a real Mk42 and BL-132
 * HE shell hit (fired with the gun as launcher, so ShellEntity marks it naval), an AGM-65G's primary blast and then its
 * secondary blasts on their own, and an 80 mm rocket. Only the AGM-65G's primary may feed a pressure front or draw a
 * rim or band; every blast still draws its fireball.
 */
public class AirBlastRuntimeClientGameTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("jeg-gametest");
    private static final int Z = 40;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getClientLevel().waitForChunksRender();
            TestServerContext server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("time set noon");
            server.runCommand("gamerule mob_griefing false");
            context.runOnClient(mc -> {
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.options.hideGui = true;
                MissileBlastRenderer.drawShockShells = true;
            });
            try {
                this.navalShell(context, server, ModEntities.MK42.get(), Mk42Entity.HE, 0);
                this.navalShell(context, server, ModEntities.BL132.get(), Bl132Entity.HE, 120);
                this.rocket(context, server, 240);
                this.maverick(context, server, 360);
            } finally {
                context.runOnClient(mc -> {
                    MissileBlastRenderer.drawShockShells = false;
                    mc.options.hideGui = false;
                });
            }
            LOGGER.info("[air-blast-runtime] COMPLETE");
        }
    }

    private void navalShell(ClientGameTestContext context, TestServerContext server, EntityType<? extends Entity> gunType,
            ShellEntity.Warhead warhead, int x) {
        String name = EntityType.getKey(gunType).getPath();
        int[] before = this.prepare(context, server, x);
        server.runOnServer(s -> {
            var level = s.overworld();
            Entity gun = gunType.create(level, EntitySpawnReason.COMMAND);
            gun.snapTo(x + 0.5D, -60.0D, Z - 60.5D, 0.0F, 0.0F);
            level.addFreshEntity(gun);
            var ballistics = gunType == ModEntities.MK42.get() ? Mk42Entity.BALLISTICS : Bl132Entity.BALLISTICS;
            level.addFreshEntity(new ShellEntity(ModEntities.CANNON_SHELL.get(), level, s.getPlayerList().getPlayers().get(0), gun,
                    new Vec3(x + 0.5D, -52.0D, Z + 0.5D), new Vec3(0.0D, -1.5D, 0.0D), ballistics, warhead));
        });
        context.waitFor(mc -> MissileBlastRenderer.blastsStarted() > before[0], 100);
        Sample sample = this.watch(context, 30, name + "_he");
        LOGGER.info("[air-blast-runtime] {} HE: blasts {} maxFronts {} rims {} bands {}", name, sample.blasts, sample.maxFronts,
                sample.rims - before[1], sample.bands - before[2]);
        check(sample.blasts.contains("/false/3"), name + " HE must arrive as a naval shell without the air blast: " + sample.blasts);
        check(!sample.blasts.contains("/true/"), name + " HE: no blast may show the air blast: " + sample.blasts);
        this.expectNone(sample, before, name + " HE");
        server.runOnServer(s -> s.overworld().getEntitiesOfClass(Entity.class, new net.minecraft.world.phys.AABB(x - 2, -64, Z - 64, x + 3, -50, Z - 56),
                e -> e.getType() == gunType).forEach(Entity::discard));
    }

    private void rocket(ClientGameTestContext context, TestServerContext server, int x) {
        int[] before = this.prepare(context, server, x);
        server.runOnServer(s -> {
            var player = s.getPlayerList().getPlayers().get(0);
            var stats = VehicleWeaponStats.get(Reference.id("vehicle_80mm_rocket"));
            BulletEntity rocket = new BulletEntity(s.overworld(), player, stats, new Vec3(0.0D, -stats.projectileSpeed(), 0.0D));
            rocket.initialisePosition(new Vec3(x + 0.5D, -50.0D, Z + 0.5D));
            s.overworld().addFreshEntity(rocket);
        });
        context.waitFor(mc -> MissileBlastRenderer.blastsStarted() > before[0], 100);
        Sample sample = this.watch(context, 30, "rocket_80mm");
        LOGGER.info("[air-blast-runtime] 80mm rocket: blasts {} maxFronts {} rims {} bands {}", sample.blasts, sample.maxFronts,
                sample.rims - before[1], sample.bands - before[2]);
        check(!sample.blasts.isEmpty() && !sample.blasts.contains("/true/"), "80 mm rocket must not show the air blast: " + sample.blasts);
        this.expectNone(sample, before, "80 mm rocket");
    }

    private void maverick(ClientGameTestContext context, TestServerContext server, int x) {
        int[] before = this.prepare(context, server, x);
        server.runOnServer(s -> {
            var level = s.overworld();
            Entity owner = EntityType.MARKER.create(level, EntitySpawnReason.COMMAND);
            owner.setPos(x + 0.5D, -40.0D, Z + 0.5D);
            level.addFreshEntity(owner);
            level.addFreshEntity(new VehicleMissileEntity(level, owner, null, new Vec3(x + 0.5D, -50.0D, Z + 0.5D),
                    new Vec3(0.0D, -1.5D, 0.0D), Reference.id("vehicle_agm65g_missile")));
        });
        context.waitFor(mc -> MissileBlastRenderer.blastsStarted() > before[0], 100);
        // The primary alone: the secondaries follow 6 to 42 ticks later, so 5 ticks in it is the only blast.
        Sample primary = this.watch(context, 5, "agm65g_primary");
        LOGGER.info("[air-blast-runtime] AGM-65G primary: blasts {} maxFronts {} rims {} bands {}", primary.blasts, primary.maxFronts,
                primary.rims - before[1], primary.bands - before[2]);
        check(primary.blasts.matches("\\S+/true/0"), "AGM-65G primary must be the one blast, with the air blast: " + primary.blasts);
        check(primary.maxFronts > 0, "AGM-65G primary must feed a pressure front");
        check(primary.rims > before[1] && primary.bands > before[2], "the forced fallback must draw the primary's rim and band");
        // Drop the primary and watch the secondaries alone.
        context.runOnClient(mc -> MissileBlastRenderer.clear());
        int[] secondaryBefore = context.computeOnClient(mc -> new int[]{MissileBlastRenderer.blastsStarted(),
                MissileBlastRenderer.shockRimsDrawn(), MissileBlastRenderer.shockBandsDrawn()});
        List<String> seen = new ArrayList<>();
        int maxFronts = 0;
        for (int tick = 0; tick < 55; tick++) {
            context.waitTicks(1);
            maxFronts = Math.max(maxFronts, this.fronts(context));
            for (String blast : context.computeOnClient(mc -> MissileBlastRenderer.describeAll()).split(" ")) {
                if (!blast.isEmpty() && !seen.contains(blast)) {
                    seen.add(blast);
                }
            }
            if (tick == 20) {
                context.takeScreenshot("airblast_runtime_agm65g_secondaries");
            }
        }
        int secondaries = context.computeOnClient(mc -> MissileBlastRenderer.blastsStarted()) - secondaryBefore[0];
        int rims = context.computeOnClient(mc -> MissileBlastRenderer.shockRimsDrawn()) - secondaryBefore[1];
        int bands = context.computeOnClient(mc -> MissileBlastRenderer.shockBandsDrawn()) - secondaryBefore[2];
        LOGGER.info("[air-blast-runtime] AGM-65G secondaries: {} blasts {} maxFronts {} rims {} bands {}", secondaries, seen, maxFronts, rims, bands);
        check(secondaries >= 4, "AGM-65G secondaries must go off: " + secondaries);
        check(seen.stream().allMatch(blast -> blast.endsWith("/false/0")), "secondaries must not show the air blast: " + seen);
        check(maxFronts == 0 && rims == 0 && bands == 0, "secondaries must feed no front, rim or band");
    }

    /** Puts the watcher 30 blocks north of the target, clears old blasts, returns {blasts, rims, bands} so far. */
    private int[] prepare(ClientGameTestContext context, TestServerContext server, int x) {
        server.runCommand("tp @p " + x + " -59 " + (Z - 30) + " 0 8");
        context.waitTicks(40);
        context.runOnClient(mc -> MissileBlastRenderer.clear());
        return context.computeOnClient(mc -> new int[]{MissileBlastRenderer.blastsStarted(), MissileBlastRenderer.shockRimsDrawn(),
                MissileBlastRenderer.shockBandsDrawn()});
    }

    private record Sample(String blasts, int maxFronts, int rims, int bands) {}

    private Sample watch(ClientGameTestContext context, int ticks, String shot) {
        String blasts = context.computeOnClient(mc -> MissileBlastRenderer.describeAll());
        int maxFronts = 0;
        for (int tick = 0; tick < ticks; tick++) {
            context.waitTicks(1);
            maxFronts = Math.max(maxFronts, this.fronts(context));
            if (tick == 3) {
                context.takeScreenshot("airblast_runtime_" + shot);
            }
        }
        return new Sample(blasts, maxFronts, context.computeOnClient(mc -> MissileBlastRenderer.shockRimsDrawn()),
                context.computeOnClient(mc -> MissileBlastRenderer.shockBandsDrawn()));
    }

    private int fronts(ClientGameTestContext context) {
        return context.computeOnClient(mc -> MissileBlastRenderer.collectShockFronts(new float[12 * 16], 16,
                mc.gameRenderer.getMainCamera().position(), 0.0F));
    }

    private void expectNone(Sample sample, int[] before, String what) {
        check(sample.maxFronts == 0, what + " must feed no pressure front, got " + sample.maxFronts);
        check(sample.rims == before[1] && sample.bands == before[2], what + " must draw no fallback rim or band");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
