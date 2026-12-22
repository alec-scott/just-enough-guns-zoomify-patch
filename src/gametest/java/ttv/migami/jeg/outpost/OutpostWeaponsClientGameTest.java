package ttv.migami.jeg.outpost;

import java.util.HashSet;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.FlakCannonEntity;
import ttv.migami.jeg.vehicle.entity.SentryEntity;
import ttv.migami.jeg.vehicle.entity.ShellGunEntity;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.projectile.ShellEntity;
import ttv.migami.jeg.vehicle.util.VehicleWeaponStats;

/**
 * A pillager airfield's weapons, what must not regress (-PgameTests=OutpostWeapons):
 * <ol>
 *   <li>Both lookout roofs carry a flak cannon, once.</li>
 *   <li>The flak picks only a hostile Survival player's aircraft in the air within 192 blocks: not an empty one, one
 *   with a Creative player or a pillager aboard, one on or near the ground, or one further off.</li>
 *   <li>Laid on an AH-6 74 blocks off, it fires its own 35 mm, bursts around it and wears it down, about 9 HP a
 *   burst at most (no one-shot), and the AH-6 survives the first two seconds after the first hit. It is not accurate
 *   (the user, 2026-12-15): it hits now and then, but no more than a third of its bursts do. Most rounds burst (a flash, a
 *   puff and a crack), and a player 21 blocks off hears them.</li>
 *   <li>The camp sentry fires real 7.62 mm rounds at a Survival player in view.</li>
 *   <li>Every armed vehicle a guard drives at the player fires its own weapons (HMG, TOW, cannon), and the airfield's
 *   enemy AH-6 launches on alert and fires its own weapons while all three flak cannons ignore it.</li>
 * </ol>
 */
public final class OutpostWeaponsClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");

    @Override
    public void runTest(ClientGameTestContext context) {
        LOG.info("[outpost-weapons] START");
        if (System.getenv("JEG_YX100_ONLY") != null) {
            try (TestSingleplayerContext world = context.worldBuilder().create()) {
                context.waitTicks(20);
                world.getServer().runOnServer(OutpostWeaponsClientGameTest::tankDamage);
            }
            return;
        }
        context.runOnClient(mc -> mc.options.renderDistance().set(12));
        if (!"airfield".equals(System.getenv("JEG_APPROACH_ONLY"))) approach(context, "field");
        approach(context, "airfield");
        if (System.getenv("JEG_APPROACH_ONLY") != null) return;
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            TestServerContext server = world.getServer();
            context.waitTicks(60);
            server.runOnServer(OutpostWeaponsClientGameTest::tankDamage);
            BlockPos origin = demo(context, server);

            // 1. The flak on both lookout roofs.
            boolean placed = false;
            for (int i = 0; i < 60 && !placed; i++) {
                context.waitTicks(10);
                placed = server.computeOnServer(s -> {
                    Site site = site(s, origin);
                    return site.staffed && gun(s, site, "flak_west") != null && gun(s, site, "flak_east") != null
                            && gun(s, site, "flak_roof") != null;
                });
                if (i % 20 == 0 || placed) {
                    String status = server.computeOnServer(s -> {
                        Site site = site(s, origin);
                        return OutpostGuards.status(s.overworld(), site) + " staffed=" + site.staffed + " assets=" + site.assets.keySet();
                    });
                    LOG.info("[outpost-weapons] staffing {}: {}", i * 10, status);
                }
            }
            if (!placed) {
                String pads = server.computeOnServer(s -> {
                    Site site = site(s, origin);
                    return padReport(s.overworld(), site, -10, 13, 9, 0, 90)
                            + " / " + padReport(s.overworld(), site, 58, 13, 9, 0, 270)
                            + " / " + padReport(s.overworld(), site, 7, 9, 41, 0, 0);
                });
                LOG.info("[outpost-weapons] flak pads: {}", pads);
            }
            check(placed, "staffed v3 airfield must have all three flak cannons");
            server.runOnServer(s -> {
                Site site = site(s, origin);
                check(site.profile.version() == 3, "expected a v3 airfield");
                checkMount(s, site, "flak_west", -10, 13, 9, 90);
                checkMount(s, site, "flak_east", 58, 13, 9, 270);
                checkMount(s, site, "flak_roof", 7, 9, 41, 0);
                var ids = java.util.Map.copyOf(site.assets);
                OutpostVehicles.armLookouts(s.overworld(), site);
                OutpostDefences.deploy(s.overworld(), site, false);
                check(ids.equals(site.assets), "redeployment changed asset IDs");
                long count = s.overworld().getEntitiesOfClass(FlakCannonEntity.class, site.bounds().inflate(4)).size();
                check(count == 3, "exactly three flak cannons expected, found " + count);
            });
            server.runCommand("tp @a " + spot(origin, -30, 1, -20));
            context.waitTicks(5);
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
            server.runCommand("execute as @p at @p facing " + spot(origin, -10, 14, 9) + " run tp @s ~ ~ ~ ~ ~");
            context.waitTicks(10);
            context.takeScreenshot("outpost_flak_roof");

            sentryStatus(server, origin, "staffed");
            // 2. Who the flak picks.
            server.runOnServer(s -> {
                ServerLevel level = s.overworld();
                Site site = site(s, origin);
                FlakCannonEntity gun = gun(s, site, "flak_west");
                ServerPlayer player = s.getPlayerList().getPlayers().getFirst();
                Vec3 near = Vec3.atBottomCenterOf(gun.blockPosition()).add(0.0D, 28.0D, -68.0D);
                Vec3 far = gun.position().add(-96, 166, 0);
                VehicleEntity heli = heli(level, near);
                check(!OutpostVehicles.hostileAircraft(level, gun, heli), "an empty aircraft must not be a target");
                check(player.startRiding(heli, true, true), "player could not board");
                check(OutpostVehicles.hostileAircraft(level, gun, heli), "a Survival player's airborne AH-6 must be a target");
                OutpostVehicles.flak(level, gun);
                check(gun.orderedTarget() == heli, "the flak must be laid on the AH-6 at 74 blocks");
                player.setGameMode(GameType.CREATIVE);
                check(!OutpostVehicles.hostileAircraft(level, gun, heli), "a Creative player's aircraft must not be a target");
                OutpostVehicles.flak(level, gun);
                check(gun.orderedTarget() == null, "the order must lift when the pilot is in Creative");
                player.setGameMode(GameType.SURVIVAL);
                heli.setPos(far);
                OutpostVehicles.flak(level, gun);
                check(gun.orderedTarget() == heli, "191.76 blocks must be in range");
                heli.setPos(far.add(0, 1, 0));
                OutpostVehicles.flak(level, gun);
                check(gun.orderedTarget() == null, "192.63 blocks must be out of range");
                int ground = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                        (int) Math.floor(near.x), (int) Math.floor(near.z));
                heli.setPos(near.x, ground + 2.0D, near.z);
                check(!OutpostVehicles.hostileAircraft(level, gun, heli), "an aircraft 2 blocks off the ground must not be a target");
                heli.setPos(near);
                heli.setOnGround(true);
                check(!OutpostVehicles.hostileAircraft(level, gun, heli), "a grounded aircraft must not be a target");
                heli.setOnGround(false);
                Pillager crew = EntityType.PILLAGER.create(level, EntitySpawnReason.COMMAND);
                crew.snapTo(near.x, near.y, near.z, 0.0F, 0.0F);
                crew.setNoAi(true);
                level.addFreshEntity(crew);
                crew.startRiding(heli, true, true);
                check(!OutpostVehicles.hostileAircraft(level, gun, heli), "an aircraft with a pillager aboard must not be a target");
                crew.discard();
                player.stopRiding();
                heli.discard();
                gun.cancelOrder();
                LOG.info("[outpost-weapons] target rules PASS");
            });
            server.runCommand("tp @a " + spot(origin, -30, 1, -20));
            context.waitTicks(10);

            // Live scan outside both the old 128-block range and the 112-block camp staffing radius.
            Vec3 extended = server.computeOnServer(s -> gun(s, site(s, origin), "flak_west").position().add(-96, 128, 0));
            int distantId = server.computeOnServer(s -> {
                VehicleEntity heli = heli(s.overworld(), extended);
                heli.setNoGravity(true);
                check(s.getPlayerList().getPlayers().getFirst().startRiding(heli, true, true), "board distant AH-6");
                return heli.getId();
            });
            int before = BulletEntity.flakBursts;
            Set<Integer> distantRounds = new HashSet<>();
            for (int tick = 0; tick < 100; tick++) {
                holdHeli(context, server, distantId, extended, false);
                distantRounds.addAll(flakRoundIds(server, origin, "flak_west"));
                context.waitTick();
            }
            server.runOnServer(s -> {
                Site site = site(s, origin);
                FlakCannonEntity west = gun(s, site, "flak_west");
                FlakCannonEntity east = gun(s, site, "flak_east");
                Entity aircraft = s.overworld().getEntity(distantId);
                check(aircraft != null && west.orderedTarget() == aircraft, "west must acquire at 160 blocks");
                check(east.orderedTarget() == null, "east must hold beyond 192 blocks");
                LOG.info("[outpost-weapons] west={} east={} eastIdle=true rounds={} bursts={}",
                        west.distanceTo(aircraft), east.distanceTo(aircraft), distantRounds.size(), BulletEntity.flakBursts - before);
                check(!distantRounds.isEmpty() && BulletEntity.flakBursts > before, "live extended fire and burst");
                s.getPlayerList().getPlayers().getFirst().stopRiding();
                aircraft.discard();
                west.cancelOrder();
                // Isolate the original close-range damage sample from the two other guns.
                for (String key : new String[]{"flak_east", "flak_roof"}) {
                    var other = gun(s, site, key);
                    other.cancelOrder();
                    other.removeTag(FlakCannonEntity.OUTPOST_TAG);
                }
            });
            server.runCommand("tp @a " + spot(origin, -30, 1, -20));
            context.waitTicks(20);

            server.runCommand("forceload add -128 -224 96 32");
            sentryStatus(server, origin, "after distant flight");
            // 3. Autonomous live flak engagement at the original ~74 blocks.
            Vec3 hoverPos = server.computeOnServer(s -> Vec3.atBottomCenterOf(gun(s, site(s, origin), "flak_west").blockPosition())
                    .add(-62.0D, 28.0D, 28.0D));
            int heliId = server.computeOnServer(s -> {
                ServerLevel level = s.overworld();
                ServerPlayer player = s.getPlayerList().getPlayers().getFirst();
                player.setGameMode(GameType.SURVIVAL);
                VehicleEntity heli = heli(level, hoverPos);
                heli.setYRot(-66.0F);
                heli.setNoGravity(true);
                heli.setOnGround(false);
                check(player.startRiding(heli, true, true), "player could not board airborne test AH-6");
                return heli.getId();
            });
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
            context.waitTicks(2);
            int[] cracks = new int[1];
            net.minecraft.client.sounds.SoundEventListener crackListener = (sound, events, range) -> {
                if (sound.getIdentifier().equals(net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE.value().location())
                        && sound.getPitch() > 1.3F) {
                    cracks[0]++;
                }
            };
            context.runOnClient(mc -> mc.getSoundManager().addListener(crackListener));
            int burstsBefore = BulletEntity.flakBursts;
            int hitsBefore = BulletEntity.flakHits;
            Set<Integer> rounds = new HashSet<>();
            boolean engagedLive = false;
            float start = server.computeOnServer(s -> ((VehicleEntity) s.overworld().getEntity(heliId)).vehicleHealth());
            float previous = start;
            float maxDrop = 0.0F;
            int firstHit = -1;
            float atFirstHitPlus40 = -1.0F;
            for (int tick = 0; tick < 240 || (firstHit >= 0 && tick <= firstHit + 40); tick++) {
                context.runOnClient(mc -> {
                    if (mc.level != null && mc.level.getEntity(heliId) instanceof VehicleEntity clientHeli) {
                        clientHeli.setPos(hoverPos);
                        clientHeli.setDeltaMovement(Vec3.ZERO);
                        clientHeli.setOnGround(false);
                    }
                });
                Object[] state = server.computeOnServer(s -> {
                    ServerLevel level = s.overworld();
                    Site site = site(s, origin);
                    FlakCannonEntity west = gun(s, site, "flak_west");
                    FlakCannonEntity east = gun(s, site, "flak_east");
                    VehicleEntity heli = level.getEntity(heliId) instanceof VehicleEntity v ? v : null;
                    if (heli == null || west == null || east == null) return new Object[]{-1.0F, new int[0], false};
                    heli.setPos(hoverPos);
                    heli.setDeltaMovement(Vec3.ZERO);
                    heli.setOnGround(false);
                    check(east.orderedTarget() == null, "uncrewed flak_east must not engage: " + east.orderedTarget());
                    check(gun(s, site, "flak_roof").orderedTarget() == null, "isolated roof flak engaged");
                    boolean locked = west.orderedTarget() == heli;
                    int[] ids = level.getEntitiesOfClass(BulletEntity.class, west.getBoundingBox().inflate(140.0D),
                            b -> b.getOwner() == west).stream().mapToInt(Entity::getId).toArray();
                    return new Object[]{heli.isWrecked() ? 0.0F : heli.vehicleHealth(), ids, locked};
                });
                float health = (Float) state[0];
                for (int id : (int[]) state[1]) rounds.add(id);
                engagedLive |= (Boolean) state[2];
                if (health < 0.0F) break;
                if (health < previous) {
                    maxDrop = Math.max(maxDrop, previous - health);
                    if (firstHit < 0) firstHit = tick;
                }
                if (firstHit >= 0 && tick == firstHit + 40) atFirstHitPlus40 = health;
                previous = health;
                if (tick == 90) context.takeScreenshot("outpost_flak_bursts");
                context.waitTick();
            }
            context.runOnClient(mc -> mc.getSoundManager().removeListener(crackListener));
            int bursts = BulletEntity.flakBursts - burstsBefore;
            int hits = BulletEntity.flakHits - hitsBefore;
            LOG.info("[outpost-weapons] flak live vs player AH-6: engaged={} rounds={} bursts={} hits={} cracks={} HP {} -> {} firstHit={} maxDrop={} +40t={}",
                    engagedLive, rounds.size(), bursts, hits, cracks[0], start, previous, firstHit, maxDrop, atFirstHitPlus40);
            check(engagedLive, "flak_west must autonomously acquire the Survival player's airborne AH-6 via the live scan");
            check(rounds.size() >= 10, "the flak must fire its own rounds: " + rounds.size());
            check(bursts >= rounds.size() * 3 / 4, "most flak rounds must burst beside the AH-6: " + bursts + " of " + rounds.size());
            check(cracks[0] >= bursts / 2, "the airborne pilot must hear the bursts: " + cracks[0] + " of " + bursts);
            check(firstHit >= 0 && firstHit < 240, "the AH-6 must be hit in 12 s: first hit " + firstHit);
            check(hits >= 1 && hits * 2 <= bursts, "the flak must hit now and then but miss most bursts: " + hits + " hits of " + bursts);
            check(maxDrop <= 12.0F, "no burst may take more than 12 HP: " + maxDrop);
            check(atFirstHitPlus40 > 0.0F, "the AH-6 must survive 2 s after the first hit: " + atFirstHitPlus40);
            check(previous < start, "the AH-6 must be worn down");

            // Switching to Creative lifts the live flak order and stops firing.
            server.runCommand("gamemode creative @a");
            for (int tick = 0; tick < 20; tick++) {
                holdHeli(context, server, heliId, hoverPos, false);
                context.waitTick();
            }
            check(server.computeOnServer(s -> gun(s, site(s, origin), "flak_west").orderedTarget() == null),
                    "live flak order must lift when pilot switches to Creative");
            Set<Integer> creativeBefore = flakRoundIds(server, origin, "flak_west");
            Set<Integer> creativeAfter = new HashSet<>();
            for (int tick = 0; tick < 20; tick++) {
                holdHeli(context, server, heliId, hoverPos, false);
                for (int id : flakRoundIds(server, origin, "flak_west")) {
                    if (!creativeBefore.contains(id)) creativeAfter.add(id);
                }
                context.waitTick();
            }
            check(creativeAfter.isEmpty(), "flak must not fire new rounds at a Creative pilot: " + creativeAfter.size());

            // Switching back to Survival re-engages, and landing on the ground ceases fire again.
            server.runCommand("gamemode survival @a");
            for (int tick = 0; tick < 20; tick++) {
                holdHeli(context, server, heliId, hoverPos, false);
                context.waitTick();
            }
            check(server.computeOnServer(s -> gun(s, site(s, origin), "flak_west").orderedTarget() != null),
                    "live flak must re-acquire when pilot returns to Survival in flight");
            Vec3 landedPos = server.computeOnServer(s -> {
                int gy = s.overworld().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                        (int) Math.floor(hoverPos.x), (int) Math.floor(hoverPos.z));
                return new Vec3(hoverPos.x, gy, hoverPos.z);
            });
            for (int tick = 0; tick < 20; tick++) {
                holdHeli(context, server, heliId, landedPos, true);
                context.waitTick();
            }
            check(server.computeOnServer(s -> gun(s, site(s, origin), "flak_west").orderedTarget() == null),
                    "live flak order must lift when the player's aircraft lands");
            Set<Integer> landedBefore = flakRoundIds(server, origin, "flak_west");
            Set<Integer> landedAfter = new HashSet<>();
            for (int tick = 0; tick < 20; tick++) {
                holdHeli(context, server, heliId, landedPos, true);
                for (int id : flakRoundIds(server, origin, "flak_west")) {
                    if (!landedBefore.contains(id)) landedAfter.add(id);
                }
                context.waitTick();
            }
            check(landedAfter.isEmpty(), "flak must not fire new rounds after landing: " + landedAfter.size());
            server.runOnServer(s -> {
                s.getPlayerList().getPlayers().getFirst().stopRiding();
                if (s.overworld().getEntity(heliId) instanceof Entity e) e.discard();
                gun(s, site(s, origin), "flak_west").cancelOrder();
                gun(s, site(s, origin), "flak_roof").addTag(FlakCannonEntity.OUTPOST_TAG);
                gun(s, site(s, origin), "flak_east").addTag(FlakCannonEntity.OUTPOST_TAG);
            });
            context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
            server.runCommand("tp @a " + spot(origin, -30, 1, -20));
            context.waitTicks(10);

            sentryStatus(server, origin, "after close flight");
        }

        // Earlier sorties can wreck the sentry and the fleet before their firing exercises begin.
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            TestServerContext server = world.getServer();
            context.waitTicks(60);
            BlockPos origin = demo(context, server);
            context.waitTicks(10);
            sentryStatus(server, origin, "fresh ground demo");
            // 4. The camp sentry's own 7.62 mm at a Survival player in view. It holds fire with a guard in its line, as it
            // should (pillagers never shoot through their own), and the alerted guards crowd its lines in the yard: for this
            // check they stand still on the runway, out of every line, and go back to their duties after it.
            server.runOnServer(s -> parkGuards(s, origin, true));
            int sentryRounds = 0;
            int[][] candidates = {{29, 1, 21}, {37, 1, 29}, {21, 1, 29}, {29, 1, 37}};
            for (int[] at : candidates) {
                server.runCommand("tp @a " + spot(origin, at[0], at[1], at[2]));
                server.runOnServer(s -> OutpostGuards.alert(s.overworld(), site(s, origin)));
                Set<Integer> seen = new HashSet<>();
                for (int tick = 0; tick < 120; tick++) {
                    seen.addAll(server.computeOnServer(s -> {
                        Site site = site(s, origin);
                        var sentryId = site.assets.get("sentry");
                        if (sentryId == null || !(s.overworld().getEntity(sentryId) instanceof SentryEntity sentry)) return Set.<Integer>of();
                        Set<Integer> ids = new HashSet<>();
                        for (BulletEntity b : s.overworld().getEntitiesOfClass(BulletEntity.class, sentry.getBoundingBox().inflate(64.0D),
                                b -> b.getOwner() == sentry)) ids.add(b.getId());
                        return ids;
                    }));
                    if (tick == 60 && !seen.isEmpty()) context.takeScreenshot("outpost_sentry_fire");
                    context.waitTick();
                }
                String why = server.computeOnServer(s -> {
                    Site site = site(s, origin);
                    ServerLevel level = s.overworld();
                    var sentryId = site.assets.get("sentry");
                    if (sentryId == null || !(level.getEntity(sentryId) instanceof SentryEntity sentry)) return "no sentry";
                    ServerPlayer player = s.getPlayerList().getPlayers().getFirst();
                    Vec3 from = sentry.position().add(0.0D, 1.9D, 0.0D);
                    Vec3 to = player.getBoundingBox().getCenter();
                    long inLine = level.getEntitiesOfClass(Pillager.class, new AABB(from, to).inflate(1.0D),
                            g -> g.getBoundingBox().inflate(0.6D).clip(from, to).isPresent()).size();
                    return "pos " + sentry.blockPosition().toShortString() + " home " + sentry.blockPosition().equals(site.at(29, 1, 29))
                            + " rider " + sentry.isVehicle() + " auto " + sentry.automatic() + " wrecked " + sentry.isWrecked()
                            + " order " + sentry.orderedTarget() + " canSee " + sentry.canSee(player)
                            + " visible " + OutpostVehicles.visible(level, site, sentry, player, 64)
                            + " guards in line " + inLine + " alert " + (level.getGameTime() < site.alertUntil)
                            + " turret " + sentry.turretYaw() + "/" + sentry.turretPitch();
                });
                LOG.info("[outpost-weapons] sentry from {}: {} rounds | {}", java.util.Arrays.toString(at), seen.size(), why);
                sentryRounds += seen.size();
                if (!seen.isEmpty()) break;
            }
            server.runOnServer(s -> parkGuards(s, origin, false));
            check(sentryRounds > 0, "the camp sentry must fire its own rounds at a player in view");

            sentryStatus(server, origin, "after sentry");
            // The convoy blocks rocket fire near the gate. Check the pickup separately with the same AI.
            var gate = origin.offset(20, 1, 62);
            var flank = origin.offset(4, 1, 68);
            var north = origin.offset(8, 1, -60);
            server.runOnServer(s -> {
                // Keep each target on solid ground even after explosive rounds crater the flat world.
                for (BlockPos stand : new BlockPos[]{gate, flank, north})
                    for (BlockPos pos : BlockPos.betweenClosed(stand.offset(-2, -1, -2), stand.offset(2, -1, 2)))
                        s.overworld().setBlockAndUpdate(pos, Blocks.BEDROCK.defaultBlockState());
            });
            server.runCommand("tp @a " + spot(origin, 20, 1, 62));
            int heldTicks = 0;
            int gateShots = -1;
            BlockPos stand = gate;
            int shots = 0;
            int heliShots = 0;
            boolean heliAirborne = false;
            boolean allGroundFired = false;
            boolean picturedGround = false;
            boolean picturedHeli = false;
            for (int tick = 0; tick < 1200 && !(heldTicks >= 30 && stand != gate && allGroundFired && heliAirborne && heliShots > 0); tick += 5) {
                if (stand == flank && tick >= 680 && allGroundFired && heliShots == 0) {
                    stand = north;
                }
                Vec3 target = Vec3.atBottomCenterOf(stand);
                server.runOnServer(s -> {
                    Site site = site(s, origin);
                    ServerLevel level = s.overworld();
                    if (level.getGameTime() >= site.alertUntil) {
                        site.readyAt = 0;
                    }
                    OutpostGuards.alert(level, site);
                    ServerPlayer player = s.getPlayerList().getPlayers().getFirst();
                    if (player.position().distanceToSqr(target) >= 1.0D) {
                        player.teleportTo(target.x, target.y, target.z);
                        player.setDeltaMovement(Vec3.ZERO);
                    }
                });
                context.waitTicks(5);
                Object[] snap = server.computeOnServer(s -> {
                    ServerLevel level = s.overworld();
                    Site site = site(s, origin);
                    boolean groundOk = true;
                    int groundTotal = 0;
                    for (String key : new String[]{"pickup_west", "pickup_east", "yx100"}) {
                        var id = site.assets.get(key);
                        if (id == null || !(level.getEntity(id) instanceof VehicleEntity v) || v.isWrecked()) {
                            groundOk = false;
                            continue;
                        }
                        groundTotal += v.outpostCrewShots();
                        if (!key.equals("pickup_east") && v.outpostCrewShots() == 0) {
                            groundOk = false;
                        }
                    }
                    for (String key : new String[]{"truck_west", "truck_east"}) {
                        var id = site.assets.get(key);
                        if (id != null && level.getEntity(id) instanceof VehicleEntity v) {
                            groundTotal += v.outpostCrewShots();
                        }
                    }
                    var hId = site.assets.get("helipad_west");
                    check(hId != null && level.getEntity(hId) instanceof VehicleEntity, "helipad_west AH-6 missing");
                    VehicleEntity heli = (VehicleEntity) level.getEntity(hId);
                    check(heli.isAlive() && !heli.isWrecked(), "helipad_west AH-6 wrecked");
                    for (String flakKey : new String[]{"flak_west", "flak_east", "flak_roof"}) {
                        FlakCannonEntity flak = gun(s, site, flakKey);
                        check(flak != null && flak.orderedTarget() != heli && !OutpostVehicles.hostileAircraft(level, flak, heli),
                                flakKey + " targeted the outpost's own pillager-crewed AH-6");
                    }
                    boolean airborne = !heli.onGround() && heli.isVehicle() && heli.getControllingPassenger() instanceof Pillager;
                    var pickup = (VehicleEntity) level.getEntity(site.assets.get("pickup_east"));
                    var player = level.players().getFirst();
                    check(player.isAlive() && !player.isCreative() && !player.isSpectator(), "fleet target must be in Survival");
                    boolean protectedLane = pickup != null && pickup.getControllingPassenger() instanceof Pillager driver
                            && OutpostGuards.local(site, pickup.blockPosition()).getZ() <= 53
                            && OutpostVehicles.visible(level, site, driver, player, 64);
                    return new Object[]{groundOk, groundTotal, airborne, heli.outpostCrewShots(), protectedLane,
                            pickup == null ? -1 : pickup.outpostCrewShots()};
                });
                allGroundFired = (Boolean) snap[0];
                shots = (Integer) snap[1];
                heliAirborne |= (Boolean) snap[2];
                heliShots = (Integer) snap[3];
                int rocketShots = (Integer) snap[5];
                if (stand == gate && (Boolean) snap[4]) {
                    if (gateShots < 0) gateShots = rocketShots;
                    check(rocketShots == gateShots, "rocket pickup fired through protected gate");
                    heldTicks += 5;
                    if (heldTicks >= 30 && tick >= 380) {
                        LOG.info("[outpost-weapons] gate hold {} ticks shots={} moving to flank {}", heldTicks, gateShots, flank);
                        stand = flank;
                    }
                }
                if (tick % 200 == 0) {
                    String status = server.computeOnServer(s -> OutpostDrivers.status(site(s, origin)));
                    LOG.info("[outpost-weapons] alert tick {}: groundShots={} heliAirborne={} heliShots={}{}",
                            tick, shots, heliAirborne, heliShots, status);
                }
                if (heliAirborne && heliShots > 0 && !picturedHeli) {
                    server.runCommand("execute as @p at @p facing entity @e[type=jeg:ah6,limit=1,sort=nearest] eyes run tp @s ~ ~ ~ ~ ~");
                    context.waitTicks(2);
                    context.takeScreenshot("outpost_heli_fire");
                    picturedHeli = true;
                }
                if (shots > 0 && !picturedGround) {
                    server.runCommand("execute as @p at @p facing " + spot(origin, 24, 2, 44) + " run tp @s ~ ~ ~ ~ ~");
                    context.waitTicks(2);
                    context.takeScreenshot("outpost_mounted_fire");
                    picturedGround = true;
                }
            }
            String fired = server.computeOnServer(s -> {
                Site site = site(s, origin);
                StringBuilder out = new StringBuilder();
                for (String key : new String[]{"pickup_west", "pickup_east", "yx100", "helipad_west"}) {
                    var id = site.assets.get(key);
                    if (id != null && s.overworld().getEntity(id) instanceof VehicleEntity v) {
                        out.append(key).append('=').append(v.vehicleDataId().getPath()).append(':').append(v.outpostCrewShots()).append(' ');
                    }
                }
                return out.toString();
            });
            LOG.info("[outpost-weapons] shots by outpost asset: {} (heliAirborne={})", fired, heliAirborne);
            check(heldTicks >= 30 && stand != gate, "crewed rocket pickup must hold fire at protected gate");
            check(heliAirborne, "helipad_west AH-6 must launch with a pillager pilot on alert: " + fired);
            check(heliShots > 0, "helipad_west AH-6 must fire its native weapons during an alert sortie: " + fired);
            check(allGroundFired, "HMG and LAV must fire their own weapons: " + fired);
        }
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            TestServerContext server = world.getServer();
            context.waitTicks(60);
            BlockPos origin = demo(context, server, true);
            context.waitTicks(20);
            server.runOnServer(s -> {
                var site = site(s, origin);
                var level = s.overworld();
                for (String key : new String[]{"pickup_west", "yx100", "truck_east", "truck_west", "helipad_west", "helipad_east"}) {
                    if (level.getEntity(site.assets.get(key)) instanceof VehicleEntity v) {
                        check(!v.isVehicle(), "unexpected crew before isolated dispatch " + key);
                        v.removeTag("jeg_outpost_vehicle");
                    }
                }
                var pickup = (VehicleEntity) level.getEntity(site.assets.get("pickup_east"));
                check(pickup != null && pickup.getType() == ModEntities.PICKUP_ROCKET.get()
                        && pickup.outpostCrewShots() == 0 && !pickup.isVehicle(), "fresh rocket pickup");
            });
            server.runCommand("tp @a " + spot(origin, 4, 1, 68));
            server.runCommand("gamemode survival @a");
            server.runOnServer(s -> OutpostGuards.alert(s.overworld(), site(s, origin)));
            boolean fired = false;
            for (int tick = 0; tick < 600 && !fired; tick += 5) {
                context.waitTicks(5);
                fired = server.computeOnServer(s -> {
                    var site = site(s, origin);
                    var level = s.overworld();
                    var pickup = (VehicleEntity) level.getEntity(site.assets.get("pickup_east"));
                    if (pickup.outpostCrewShots() == 0) return false;
                    check(pickup.getControllingPassenger() instanceof Pillager driver && OutpostResponse.assigned(driver)
                            && !pickup.isWrecked(), "rocket pickup must fire with its assigned driver");
                    LOG.info("[outpost-weapons] isolated {} shots={} at {} target={}", pickup.vehicleDataId(),
                            pickup.outpostCrewShots(), pickup.position(), level.players().getFirst().position());
                    return true;
                });
            }
            check(fired, "pickup_east must fire its own rockets on the clear approach");
            LOG.info("[outpost-weapons] COMPLETE");
        } catch (Throwable failure) {
            LOG.error("[outpost-weapons] FAILED: {}", failure.getMessage());
            throw failure;
        }
    }

    private static void sentryStatus(TestServerContext server, BlockPos origin, String stage) {
        server.runOnServer(s -> {
            var id = site(s, origin).assets.get("sentry");
            var level = s.overworld();
            if (id != null && level.getEntity(id) instanceof SentryEntity gun) {
                LOG.info("[outpost-weapons] sentry {} {} hp={} wrecked={}", stage, id,
                        gun.vehicleHealth(), gun.isWrecked());
            } else LOG.info("[outpost-weapons] sentry {} {} absent", stage, id);
        });
    }

    private static BlockPos demo(ClientGameTestContext context, TestServerContext server) {
        return demo(context, server, false);
    }

    private static BlockPos demo(ClientGameTestContext context, TestServerContext server, boolean creative) {
        server.runCommand("difficulty normal");
        // The test world spawns no mobs; an outpost staffs (and arms) itself only where mobs may spawn.
        server.runCommand("gamerule spawn_mobs true");
        server.runCommand(creative ? "gamemode creative @a" : "gamemode survival @a");
        server.runCommand("time set noon");
        server.runCommand("gamerule doDaylightCycle false");
        server.runCommand("effect give @a minecraft:resistance infinite 255 true");
        server.runCommand("tp @a 0.5 -60 0.5 180 0");
        context.waitTicks(40);
        server.runCommand("execute as @p at @p run jeg outpost demo airfield");
        context.waitTicks(5);
        return server.computeOnServer(s -> {
            var sites = OutpostSites.get(s.overworld()).all.values();
            check(sites.size() == 1, "the demo airfield must be registered: " + sites.size());
            Site site = sites.iterator().next();
            check(site.variant == Outposts.AIRFIELD, "wrong variant " + site.variant);
            return site.origin;
        });
    }

    private static void approach(ClientGameTestContext context, String variant) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            TestServerContext server = world.getServer();
            context.waitTicks(60);
            server.runCommand("difficulty normal");
            boolean airfield = variant.equals("airfield");
            server.runCommand("gamerule spawn_mobs " + !airfield);
            server.runCommand("gamemode creative @a");
            server.runCommand("effect give @a minecraft:resistance infinite 255 true");
            server.runCommand("tp @a 0.5 -60 0.5 180 0");
            context.waitTicks(40);
            server.runCommand("execute as @p at @p run jeg outpost demo " + variant);
            context.waitTicks(30);
            BlockPos origin = server.computeOnServer(s -> {
                check(s.overworld().players().size() == 1, "single approaching player");
                return OutpostSites.get(s.overworld()).all.values().iterator().next().origin;
            });
            Vec3 center = Vec3.atBottomCenterOf(origin.offset(24, 1, 24));
            Vec3 outside = airfield ? center.add(-132, 178, -22) : center.add(0, 132, 0);
            Vec3 inside = airfield ? center.add(-32, 18, -36) : center.add(0, 102, 72);
            int id = server.computeOnServer(s -> {
                VehicleEntity ride = heli(s.overworld(), outside);
                ride.setNoGravity(true);
                check(s.overworld().players().getFirst().startRiding(ride, true, true), "board AH-6");
                return ride.getId();
            });
            server.runCommand("gamemode survival @a");
            if (airfield) {
                server.runOnServer(s -> {
                    Site site = site(s, origin);
                    check(!site.staffed && site.assets.isEmpty(), "first approach before staffing");
                });
                server.runCommand("gamerule spawn_mobs true");
            }
            observe(context, server, origin, id, outside, false, variant + " outside");
            if (airfield) {
                Vec3 edge = server.computeOnServer(s -> {
                    Site site = site(s, origin);
                    check(!site.staffed && gun(s, site, "flak_west") != null, "first visit arms loaded roof");
                    LOG.info("[approach] first visit staffed={} assets={}", site.staffed, site.assets.keySet());
                    return gun(s, site, "flak_west").position().add(-96, 166, 0);
                });
                Set<Integer> west = new HashSet<>();
                Set<Integer> east = new HashSet<>();
                for (int tick = 0; tick < 100; tick++) {
                    holdHeli(context, server, id, edge, false);
                    context.waitTick();
                    if (tick < 16) continue;
                    west.addAll(flakRoundIds(server, origin, "flak_west"));
                    east.addAll(flakRoundIds(server, origin, "flak_east"));
                }
                server.runOnServer(s -> {
                    Site site = site(s, origin);
                    Entity ride = s.overworld().getEntity(id);
                    FlakCannonEntity gun = gun(s, site, "flak_west");
                    check(gun.orderedTarget() == ride && Math.abs(gun.distanceTo(ride) - 191.76) < .2,
                            "live west gun at range boundary");
                    LOG.info("[approach] flak distance={} rounds={} outside rounds={}", gun.distanceTo(ride), west.size(), east.size());
                });
                check(!west.isEmpty() && east.isEmpty(), "flak range limit");
            }
            observe(context, server, origin, id, inside, true, variant + " pilot");
            if (!airfield) observe(context, server, origin, id, center.add(0, 32, 74), true, "field 81");
            server.runCommand("gamemode creative @a");
            observe(context, server, origin, id, inside, false, variant + " Creative");
            server.runOnServer(s -> {
                s.overworld().players().getFirst().stopRiding();
                s.overworld().getEntity(id).discard();
            });
            if (airfield) {
                server.runCommand("tp @a -32.5 -60 -99.5");
                server.runCommand("gamemode survival @a");
                observe(context, server, origin, -1, null, false, "ground beyond 64");
                server.runCommand("tp @a -32.5 -60 -92.5");
                observe(context, server, origin, -1, null, true, "ground at 62");
                server.runCommand("tp @a -32.5 -60 -48.5");
                server.runCommand("gamemode survival @a");
                observe(context, server, origin, -1, null, true, "airfield outer pad");
                server.runCommand("gamemode creative @a");
                server.runCommand("execute as @p at @p run jeg outpost alert");
                server.runCommand("tp @a 0.5 -60 45.5");
                context.waitTicks(120);
                server.runOnServer(s -> {
                    Site site = site(s, origin);
                    check(site.alertUntil <= s.overworld().getGameTime() && site.readyAt > s.overworld().getGameTime(),
                            "regrouped during cooldown");
                });
                server.runCommand("tp @a -32.5 -60 -48.5");
                server.runCommand("gamemode survival @a");
                observe(context, server, origin, -1, null, true, "airfield ground re-entry");
                int returning = server.computeOnServer(s -> {
                    VehicleEntity ride = heli(s.overworld(), inside);
                    ride.setNoGravity(true);
                    check(s.overworld().players().getFirst().startRiding(ride, true, true), "return to AH-6");
                    return ride.getId();
                });
                observe(context, server, origin, returning, inside, true, "airfield pilot re-entry");
                server.runOnServer(s -> {
                    s.overworld().players().getFirst().stopRiding();
                    s.overworld().getEntity(returning).discard();
                });
                server.runCommand("gamemode spectator @a");
                observe(context, server, origin, -1, null, false, "Spectator");
                server.runCommand("gamemode creative @a");
                server.runOnServer(s -> {
                    ServerLevel level = s.overworld();
                    ServerPlayer player = level.players().getFirst();
                    FlakCannonEntity captured = gun(s, site(s, origin), "flak_east");
                    check(player.startRiding(captured, true, true), "capture flak");
                    player.stopRiding();
                    check(!captured.outpostOwned() && captured.orderedTarget() == null, "capture cancels orders");
                    FlakCannonEntity placed = ModEntities.FLAK.get().create(level, EntitySpawnReason.COMMAND);
                    placed.setPos(captured.position());
                    VehicleEntity aircraft = heli(level, captured.position().add(-96, 128, 0));
                    player.setGameMode(GameType.SURVIVAL);
                    check(player.startRiding(aircraft, true, true), "board after capture");
                    OutpostVehicles.flak(level, captured);
                    OutpostVehicles.flak(level, placed);
                    check(!placed.outpostOwned() && FlakCannonEntity.SEARCH_RANGE == 128
                            && placed.orderedTarget() == null && captured.orderedTarget() == null, "private flak");
                });
            }
        }
    }

    private static void observe(ClientGameTestContext context, TestServerContext server, BlockPos origin,
                                int id, Vec3 pos, boolean attack, String label) {
        Set<Integer> seen = new HashSet<>();
        int targets = 0;
        for (int tick = 0; tick < (attack ? 90 : 32); tick++) {
            if (id >= 0) holdHeli(context, server, id, pos, false);
            context.waitTick();
            if (tick < (attack ? 4 : 12)) continue;
            targets = server.computeOnServer(s -> {
                ServerLevel level = s.overworld();
                Site site = site(s, origin);
                ServerPlayer player = level.players().getFirst();
                for (BulletEntity b : level.getEntitiesOfClass(BulletEntity.class, new AABB(site.center).inflate(100),
                        b -> b.tickCount <= 3 && b.getOwner() instanceof Pillager guard
                                && site.homes.containsKey(guard.getUUID()) && guard.getTarget() == player))
                    seen.add(b.getId());
                return (int) site.homes.keySet().stream().map(level::getEntity)
                        .filter(e -> e instanceof Pillager p && p.getTarget() == player).count();
            });
            if (attack && !seen.isEmpty() && tick >= 12) break;
            if (!attack) check(targets == 0, label + " stale targets " + targets);
        }
        LOG.info("[approach] {} targets={} new guard rounds={}", label, targets, seen.size());
        check(attack == !seen.isEmpty(), label + " expected fire=" + attack + " targets=" + targets);
    }

    /** Stands the site's guards on foot still on the runway, out of the sentry's lines (or lets them go again). */
    private static void parkGuards(MinecraftServer s, BlockPos origin, boolean park) {
        Site site = site(s, origin);
        var guards = s.overworld().getEntitiesOfClass(Pillager.class, new AABB(site.center).inflate(96.0D),
                g -> g.entityTags().contains("jeg_outpost_guard") && !g.isPassenger());
        int i = 0;
        for (Pillager guard : guards) {
            if (park) {
                BlockPos at = site.at(20 + 2 * (i % 5), 1, -28 + 2 * (i / 5));
                guard.getNavigation().stop();
                guard.setTarget(null);
                guard.teleportTo(at.getX() + 0.5D, at.getY(), at.getZ() + 0.5D);
                guard.setNoAi(true);
                i++;
            } else {
                BlockPos home = site.homes.get(guard.getUUID());
                guard.setNoAi(false);
                guard.getNavigation().stop();
                guard.setTarget(null);
                if (home != null) {
                    guard.teleportTo(home.getX() + 0.5D, home.getY(), home.getZ() + 0.5D);
                }
            }
        }
        if (!park) {
            OutpostDrivers.endDrill(site);
            site.alertUntil = 0;
            site.readyAt = 0;
        }
    }

    private static void holdHeli(ClientGameTestContext context, TestServerContext server, int heliId, Vec3 pos, boolean grounded) {
        context.runOnClient(mc -> {
            if (mc.level != null && mc.level.getEntity(heliId) instanceof VehicleEntity clientHeli) {
                clientHeli.setPos(pos);
                clientHeli.setDeltaMovement(Vec3.ZERO);
                clientHeli.setOnGround(grounded);
            }
        });
        server.runOnServer(s -> {
            if (s.overworld().getEntity(heliId) instanceof VehicleEntity heli) {
                heli.setPos(pos);
                heli.setDeltaMovement(Vec3.ZERO);
                heli.setOnGround(grounded);
            }
        });
    }

    private static Set<Integer> flakRoundIds(TestServerContext server, BlockPos origin, String flakKey) {
        return server.computeOnServer(s -> {
            FlakCannonEntity gun = gun(s, site(s, origin), flakKey);
            if (gun == null) return Set.of();
            Set<Integer> ids = new HashSet<>();
            for (BulletEntity b : s.overworld().getEntitiesOfClass(BulletEntity.class, gun.getBoundingBox().inflate(140.0D),
                    b -> b.getOwner() == gun)) ids.add(b.getId());
            return ids;
        });
    }

    private static Site site(MinecraftServer s, BlockPos origin) {
        return OutpostSites.get(s.overworld()).all.get(origin);
    }

    private static void checkMount(MinecraftServer server, Site site, String key, int x, int y, int z, float yaw) {
        var gun = gun(server, site, key);
        var expected = Vec3.atBottomCenterOf(site.at(x, y, z));
        check(gun != null && gun.outpostOwned() && OutpostSites.get(server.overworld()).owner(gun.getUUID()) == site,
                key + " missing or unowned");
        check(gun.position().equals(expected), key + " at " + gun.position() + " expected " + expected);
        check(Math.abs(net.minecraft.util.Mth.wrapDegrees(gun.getYRot() - yaw - site.rotation.ordinal() * 90F)) < .01F,
                key + " initial yaw " + gun.getYRot());
        LOG.info("[outpost-weapons] {} owned at {} yaw={}", key, gun.position(), gun.getYRot());
    }

    private static FlakCannonEntity gun(MinecraftServer s, Site site, String key) {
        var id = site.assets.get(key);
        return id != null && s.overworld().getEntity(id) instanceof FlakCannonEntity gun ? gun : null;
    }

    private static VehicleEntity heli(ServerLevel level, Vec3 at) {
        VehicleEntity heli = ModEntities.AH6.get().create(level, EntitySpawnReason.COMMAND);
        heli.snapTo(at.x, at.y, at.z, 180.0F, 0.0F);
        level.addFreshEntity(heli);
        return heli;
    }

    private static String spot(BlockPos origin, int x, int y, int z) {
        BlockPos p = origin.offset(x, y, z);
        return (p.getX() + 0.5D) + " " + p.getY() + " " + (p.getZ() + 0.5D);
    }

    /** Why a flak pad is refused (OutpostVehicles.place's checks), for the log. */
    private static String padReport(ServerLevel level, Site site, int x, int y, int z, double shiftX, float yaw) {
        BlockPos pad = site.at(x, y, z);
        FlakCannonEntity probe = ttv.migami.jeg.init.ModEntities.FLAK.get().create(level, net.minecraft.world.entity.EntitySpawnReason.STRUCTURE);
        probe.snapTo(pad, yaw + site.rotation.ordinal() * 90F, 0);
        BlockPos step = site.at(x + 1, y, z).subtract(pad);
        probe.setPos(probe.position().add(step.getX() * shiftX, 0.0D, step.getZ() * shiftX));
        probe.refreshDimensions();
        AABB box = probe.getBoundingBox();
        StringBuilder blocks = new StringBuilder();
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY, box.minZ),
                BlockPos.containing(box.maxX - 1.0E-4D, box.maxY - 1.0E-4D, box.maxZ - 1.0E-4D))) {
            if (!level.getBlockState(pos).getCollisionShape(level, pos).isEmpty())
                blocks.append(pos.toShortString()).append('=').append(level.getBlockState(pos).getBlock().getDescriptionId()).append(' ');
        }
        return pad.toShortString() + " below=" + level.getBlockState(pad.below()).getBlock().getDescriptionId()
                + " box=" + box + " blocks=[" + blocks + "] entities="
                + level.getEntities(probe, box, e -> e.isAlive() && !e.isSpectator());
    }

    private static void tankDamage(MinecraftServer server) {
        ServerLevel level = server.overworld();
        ServerPlayer player = level.players().getFirst();
        Vec3 start = player.position();
        Pillager guard = EntityType.PILLAGER.create(level, EntitySpawnReason.COMMAND);
        guard.setPos(start);
        level.addFreshEntity(guard);
        try {
            var driver = VehicleEntity.class.getDeclaredField("yardDriver");
            driver.setAccessible(true);
            var owner = ShellEntity.class.getDeclaredField("ownerId");
            owner.setAccessible(true);
            for (int test = 0; test < 6; test++) {
                boolean naval = test == 5;
                int slot = naval ? 1 : test;
                ShellGunEntity gun = naval ? ModEntities.MK42.get().create(level, EntitySpawnReason.COMMAND)
                        : ModEntities.YX100.get().create(level, EntitySpawnReason.COMMAND);
                gun.setPos(start.add(0, 40, 0));
                level.addFreshEntity(gun);
                gun.addEnergy(gun.maxVehicleEnergy());
                // Skip the site reservation but exercise the normal mounted weapon controller.
                driver.set(gun, guard);
                check(guard.startRiding(gun, true, true), "seat guard");
                gun.outpostCrewEnsureAmmo(true);
                var weapon = gun.vehicleData().defaults().weapons().get(slot);
                check(gun.selectAiWeaponForSeat(0, slot), "select " + weapon.weaponId());
                gun.setAiWeaponControl(guard, true, false);
                gun.tick();
                check(gun.outpostCrewShots() == 1, "guard fire " + weapon.weaponId() + " ammo=" + gun.vehicleWeaponSlotAmmo(slot));
                AABB area = gun.getBoundingBox().inflate(16);
                guard.stopRiding();
                if (slot == 4) {
                    BulletEntity round = level.getEntitiesOfClass(BulletEntity.class, area, b -> b.getOwner() == guard).getFirst();
                    var damage = BulletEntity.class.getDeclaredField("DATA_DAMAGE");
                    damage.setAccessible(true);
                    @SuppressWarnings("unchecked")
                    var key = (net.minecraft.network.syncher.EntityDataAccessor<Float>) damage.get(null);
                    check(round.getEntityData().get(key) == VehicleWeaponStats.get(weapon.weaponId()).damage() * 0.5F,
                            "coax scaled once");
                    round.discard();
                } else {
                    ShellEntity shell = level.getEntitiesOfClass(ShellEntity.class, area).getFirst();
                    check(owner.getInt(shell) == guard.getId(), "guard owns shot");
                    check(player.startRiding(gun, true, true), "capture gun");
                    if (slot <= 1) {
                        checkImpact(level, shell, slot, 0.5F);
                        int other = 1 - slot;
                        check(gun.selectAiWeaponForSeat(0, other), "select after capture");
                        gun.setAiWeaponControl(player, true, false);
                        gun.tick();
                        ShellEntity captured = level.getEntitiesOfClass(ShellEntity.class, area).getFirst();
                        check(owner.getInt(captured) == player.getId(), "player owns shot");
                        checkImpact(level, captured, other, 1.0F);
                    } else {
                        var split = ShellEntity.class.getDeclaredMethod(slot == 2 ? "dispense" : "burst",
                                slot == 2 ? new Class<?>[]{ServerLevel.class} : new Class<?>[]{ServerLevel.class, Entity.class});
                        split.setAccessible(true);
                        shell.setPos(start.add(0, 70, 0));
                        if (slot == 2) split.invoke(shell, level);
                        else split.invoke(shell, level, null);
                        var children = level.getEntitiesOfClass(ShellEntity.class, shell.getBoundingBox().inflate(5));
                        check(!children.isEmpty(), "missing submunitions");
                        checkImpact(level, children.getFirst(), slot, 0.5F);
                        children.forEach(Entity::discard);
                    }
                    player.stopRiding();
                }
                gun.discard();
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        } finally {
            guard.discard();
            player.teleportTo(start.x, start.y, start.z);
        }
        LOG.info("[tank] PASS");
    }

    private static void checkImpact(ServerLevel level, ShellEntity shell, int slot, float scale) throws ReflectiveOperationException {
        class Target extends Pillager {
            float damage;

            Target(ServerLevel world, Vec3 at) {
                super(EntityType.PILLAGER, world);
                setPos(at);
                world.addFreshEntity(this);
            }

            @Override
            public boolean hurtServer(ServerLevel world, DamageSource source, float amount) {
                damage += amount;
                return true;
            }
        }
        Vec3 centre = shell.position().add(0, 32, 0);
        shell.setPos(centre);
        Target direct = new Target(level, centre);
        Target splash = new Target(level, centre);
        var burst = ShellEntity.class.getDeclaredMethod("burst", ServerLevel.class, Entity.class);
        burst.setAccessible(true);
        burst.invoke(shell, level, direct);
        float hit = direct.damage - splash.damage;
        LOG.info("[tank] slot={} scale={} direct={} centre={} radius={}", slot, scale, hit, splash.damage, shell.warhead().blastRadius());
        check(hit == new float[]{250, 450, 100, 12}[slot] * scale, "direct " + hit);
        check(splash.damage == new float[]{120, 120, 50, 0}[slot] * scale, "splash " + splash.damage);
        check(shell.warhead().blastRadius() == new float[]{10, 3, 3, 0}[slot], "radius");
        direct.discard();
        splash.discard();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
