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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.AutoDefenceEntity;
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
                        .get(Reference.id("outpost/regional/yard_" + name)).isPresent());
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
        for (int x = (core.getX() - 16) >> 4; x <= (core.getX() + 63) >> 4; x++)
            for (int z = (core.getZ() - 32) >> 4; z <= (core.getZ() + 47) >> 4; z++) level.getChunk(x, z);
        for (var pos : BlockPos.betweenClosed(core.offset(-16, 0, -32), core.offset(63, 0, 47)))
            level.setBlock(pos, Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(feet.below(), Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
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
        check(site.profile.version() > 0 && site.profile.battery().isEmpty(), name + " demo profile");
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
        boolean sentry = site.assets.containsKey("sentry");
        check(!sentry || sentryRounds > 0, name + " sentry never fired at the player");
        LOG.info("REGIONAL-CREW {} guards={} defences={} sentryRounds={} assets={}", name, guards, defences, sentryRounds,
                site.assets.keySet());
    }

    private static void check(boolean ok, String message) {
        if (!ok) {
            LOG.error("REGIONAL-CREW failed {}", message);
            throw new AssertionError(message);
        }
    }
}
