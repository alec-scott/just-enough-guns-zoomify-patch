package ttv.migami.jeg.outpost;

import java.util.HashSet;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.AutoDefenceEntity;
import ttv.migami.jeg.vehicle.entity.FlakCannonEntity;
import ttv.migami.jeg.vehicle.entity.SentryEntity;

public final class OutpostRegionalCrewClientGameTest implements FabricClientGameTest {
    private static final Logger LOG = LoggerFactory.getLogger("jeg-gametest");

    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode survival @a");
            server.runCommand("effect give @a minecraft:resistance infinite 5 true");
            server.runCommand("difficulty normal");
            server.runCommand("gamerule spawn_mobs true");
            for (int variant = 1; variant <= Outposts.STOCKADE; variant++) {
                final int v = variant;
                String name = Outposts.variantName(v);
                boolean present = server.computeOnServer(s -> s.getResourceManager() != null && s.overworld().getStructureManager()
                        .get(Reference.id("outpost/v3/regional/yard_" + name)).isPresent());
                check(present, name + " template absent");
                check(server.computeOnServer(s -> place(s.overworld(), v, name)), name + " demo missing");
                Set<Integer> rounds = new HashSet<>();
                for (int tick = 0; tick < 160; tick++) {
                    if (tick % 4 == 0) rounds.addAll(server.computeOnServer(s -> sentryRounds(s.overworld(), v)));
                    context.waitTick();
                }
                server.runOnServer(s -> verify(s.overworld(), v, name, rounds.size()));
            }
            LOG.info("REGIONAL-CREW COMPLETE all seven demos");
        }
    }

    private static BlockPos origin(int variant) {
        // Four stacked layers per column keep every site inside build height; families 5..7 use a second column.
        var pos = new BlockPos(-24 + (variant > 4 ? 400 : 0), -45 + 100 * ((variant - 1) % 4), -64);
        if (pos.getY() < -64 || pos.getY() + 30 > 319) throw new AssertionError("origin out of build height " + pos);
        return pos;
    }

    private static boolean place(ServerLevel level, int variant, String name) {
        var core = origin(variant);
        var feet = core.offset(24, 1, 64);
        // Keep pursuing guards on solid ground past the player on every stacked layer.
        var end = core.offset(63, 0, 79);
        for (int x = (core.getX() - 16) >> 4; x <= end.getX() >> 4; x++)
            for (int z = (core.getZ() - 32) >> 4; z <= end.getZ() >> 4; z++) level.getChunk(x, z);
        for (var pos : BlockPos.betweenClosed(core.offset(-16, 0, -32), end))
            level.setBlock(pos, Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        var player = level.players().getFirst();
        player.teleportTo(feet.getX() + .5, feet.getY(), feet.getZ() + .5);
        player.setOnGround(true);
        var server = level.getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withEntity(player), "jeg outpost demo " + name);
        return OutpostSites.get(level).all.get(core) instanceof Site site && site.variant == variant;
    }

    private static Set<Integer> sentryRounds(ServerLevel level, int variant) {
        Site site = OutpostSites.get(level).all.get(origin(variant));
        var ids = new HashSet<Integer>();
        if (site == null || !(level.getEntity(site.assets.get("sentry")) instanceof SentryEntity sentry)) return ids;
        for (BulletEntity b : level.getEntitiesOfClass(BulletEntity.class, sentry.getBoundingBox().inflate(64), b -> b.getOwner() == sentry))
            ids.add(b.getId());
        return ids;
    }

    private static void verify(ServerLevel level, int variant, String name, int sentryRounds) {
        Site site = OutpostSites.get(level).all.get(origin(variant));
        OutpostGuards.staff(level, site);
        check(site.profile.version() == 3 && site.profile.battery().isEmpty(), name + " demo profile");
        check(site.staffed && site.homes.values().containsAll(OutpostGuards.posts(site)), name + " not staffed");
        check(OutpostDefences.complete(site) && OutpostDefences.mounts(site).size() == 2, name + " missing roof guns");
        for (var mount : OutpostDefences.mounts(site)) {
            var entity = level.getEntity(site.assets.get(mount.key()));
            check(entity instanceof AutoDefenceEntity gun && gun.blockPosition().equals(mount.pos(site))
                    && OutpostDefences.manned(level, gun), name + " unmanned or displaced " + mount.key());
        }
        int guards = 0, defences = 0;
        for (var id : site.homes.keySet()) {
            check(level.getEntity(id) instanceof Pillager g && g.isAlive() && g.isPersistenceRequired()
                    && g.entityTags().contains("jeg_outpost_guard"), name + " guard " + id);
            guards++;
        }
        for (var e : site.assets.entrySet()) {
            if (!(level.getEntity(e.getValue()) instanceof AutoDefenceEntity gun)) continue;
            defences++;
            check(gun.isAlive() && !gun.isWrecked(), name + " " + e.getKey() + " dead or wrecked");
            // Flak is ordered by explicit Pillager orders, not an adjacent rider; only record who stands near it.
            int near = level.getEntitiesOfClass(Pillager.class, gun.getBoundingBox().inflate(6), g -> g.isAlive()
                    && g.entityTags().contains("jeg_outpost_guard")).size();
            LOG.info("REGIONAL-CREW {} {} guards within 6 blocks={}", name, e.getKey(), near);
            check(!(gun instanceof SentryEntity) || near > 0 || OutpostDefences.mountOf(site, gun) != null && OutpostDefences.manned(level, gun), name + " sentry has no crew within reach");
        }
        if (variant == Outposts.AIRFIELD) verifyLookouts(level, site);
        boolean sentry = site.assets.containsKey("sentry");
        check(!sentry || sentryRounds > 0, name + " sentry never fired at the player");
        LOG.info("REGIONAL-CREW {} guards={} defences={} sentryRounds={} assets={}", name, guards, defences, sentryRounds,
                site.assets.keySet());
    }

    private static void verifyLookouts(ServerLevel level, Site site) {
        var guns = level.getEntitiesOfClass(FlakCannonEntity.class, site.bounds().inflate(4));
        check(guns.size() == 3, "airfield flak count " + guns.size());
        for (String key : new String[]{"flak_west", "flak_east", "flak_roof"}) {
            var pad = switch (key) {
                case "flak_west" -> site.at(-10, 13, 9);
                case "flak_east" -> site.at(58, 13, 9);
                default -> site.at(7, 9, 41);
            };
            check(guns.stream().anyMatch(g -> g.getUUID().equals(site.assets.get(key)) && g.outpostOwned()
                    && OutpostSites.get(level).owner(g.getUUID()) == site
                    && g.position().equals(Vec3.atBottomCenterOf(pad))), key + " not centred and owned at " + pad);
        }
        LOG.info("REGIONAL-CREW three owned and centred airfield flak");

        // Earlier v3 airfields have the same profile but no iron footing. Only confirmed losses may move.
        for (int side : new int[]{-1, 1}) {
            String key = side < 0 ? "flak_west" : "flak_east";
            int x = side < 0 ? -10 : 58;
            var old = site.assets.get(key);
            for (int y : new int[]{11, 12})
                level.setBlock(site.at(x, y, 9), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(site.at(x + 1, 12, 4), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            for (int i = 1; i <= 2; i++)
                level.setBlock(site.at(x + i, 11, 3), Blocks.POLISHED_ANDESITE.defaultBlockState(), Block.UPDATE_CLIENTS);
            OutpostVehicles.armLookouts(level, site);
            check(old.equals(site.assets.get(key)), key + " relocated before loss");
            level.getEntity(old).discard();
            site.lostAssets.put(old, true);
            OutpostVehicles.replace(level, site);
            var pos = site.at(x + side * 2, 12, 2);
            var step = site.at(x + side * 3, 12, 2).subtract(pos);
            var expected = Vec3.atBottomCenterOf(pos).add(step.getX() * .25, 0, step.getZ() * .25);
            var replacement = level.getEntity(site.assets.get(key));
            LOG.info("REGIONAL-CREW {} fallback expected={} actual={} support={} slab={}", key, expected,
                    replacement == null ? "absent" : replacement.position(), level.getBlockState(pos.below()),
                    level.getBlockState(site.at(x + 1, 12, 4)));
            check(replacement instanceof FlakCannonEntity gun && gun.outpostOwned()
                    && gun.position().equals(expected), key + " old lookout fallback " + expected);
        }
        LOG.info("REGIONAL-CREW old v3 lookout fallback passed");
    }

    private static void check(boolean ok, String message) {
        if (!ok) {
            LOG.error("REGIONAL-CREW failed {}", message);
            throw new AssertionError(message);
        }
    }
}
