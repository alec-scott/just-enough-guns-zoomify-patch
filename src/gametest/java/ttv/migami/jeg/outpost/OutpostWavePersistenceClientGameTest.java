package ttv.migami.jeg.outpost;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.level.GameType;
import ttv.migami.jeg.outpost.OutpostRepairData.Job;
import ttv.migami.jeg.outpost.OutpostSites.Site;

/**
 * Persistence of the final-stand wave budget, which lives in {@link OutpostRepairData.Job} (waveRemaining, waveNext,
 * waveEnd), separate from the correlated {@link Site} record (homes, responders, vacancies).
 *
 * Exercised: real production codecs ({@code Job.CODEC}, {@code OutpostRepairData.CODEC}, {@code Site.CODEC}) through
 * NbtOps and a compressed NBT file on disk, real defeat via {@code OutpostRepair.service}, real partial dispatch via
 * {@code OutpostFinalStand.service}, with a living Survival attacker in range at the field and the airfield.
 * NOT exercised: a real server stop/start or the SavedData file writer; the decoded state is installed over the live
 * job map and the live Site collections (Site identity is required by the {@code loaded} set).
 * Game time is frozen; service is driven with explicit {@code now} values.
 */
public final class OutpostWavePersistenceClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty peaceful");
            server.runCommand("gamerule spawn_mobs true");
            server.runOnServer(s -> OutpostRepairClientGameTest.place(s.overworld()));
            context.waitTicks(60);
            server.runCommand("difficulty normal");
            context.waitTicks(800);
            server.runCommand("tick freeze");
            context.waitTicks(5);
            Site[] sites = new Site[4];
            server.runOnServer(s -> {
                for (var site : OutpostSites.get(s.overworld()).loaded) sites[site.variant - 1] = site;
            });
            server.runOnServer(s -> {
                run(s.overworld(), sites[0]);
                run(s.overworld(), sites[3]);
            });
            System.out.println("WAVE PERSISTENCE PASS field and airfield: partial resume, expiry, exhausted, expired, old save, vacancies");
        }
    }

    private static void run(ServerLevel level, Site site) {
        String tag = Outposts.variantName(site.variant);
        var data = level.getDataStorage().computeIfAbsent(OutpostRepairData.TYPE);
        var repair = OutpostRepair.get(level);
        var player = level.players().getFirst();
        player.teleportTo(site.center.getX() + .5, site.center.getY() + 2, site.center.getZ() + .5);
        player.setGameMode(GameType.SURVIVAL);
        long t0 = level.getGameTime();
        int total = 3 * OutpostGuards.posts(site).size();

        // Real defeat, then one real burst: partial dispatch.
        for (int x = 22; x <= 26; x++) for (int z = 5; z <= 9; z++) level.removeBlock(site.at(x, 10, z), false);
        check(repair.defeated(site), tag + " not defeated by floor removal");
        var job = data.jobs.get(site.origin);
        check(job != null && job.waveRemaining == total && job.waveEnd == t0 + 160, tag + " begin state remaining=" + (job==null?-1:job.waveRemaining) + " expected=" + total + " end=" + (job==null?-1:job.waveEnd) + " t0=" + t0 + " canSpawn=" + OutpostGuards.canSpawn(level) + " enabled=" + Outposts.enabled(level));
        long expiry = job.waveEnd;
        repair.service(level, site, t0); // first due scan: one burst only
        check(job.waveRemaining > 0 && job.waveRemaining < total, tag + " not partially dispatched: " + job.waveRemaining + "/" + total);
        check(hostileGuardExists(level, site, player), tag + " attacker is not eligible, test would be vacuous");
        int spawnedBefore = finalStand(level, site).size();
        check(spawnedBefore == total - job.waveRemaining, tag + " spawned " + spawnedBefore + " vs budget used " + (total - job.waveRemaining));
        int remaining = job.waveRemaining;
        long next = job.waveNext;
        // Correlated vacancy records on the site (defeat cleared the real ones; add two posts as vacant).
        var posts = OutpostGuards.posts(site);
        site.vacancies.clear();
        site.vacancies.add(posts.get(0));
        site.vacancies.add(posts.get(1));

        // Encode job store and site, through NbtOps and a real compressed file.
        Tag jobsTag = OutpostRepairData.CODEC.encodeStart(NbtOps.INSTANCE, data).getOrThrow();
        Tag siteTag = Site.CODEC.encodeStart(NbtOps.INSTANCE, site).getOrThrow();
        var root = new CompoundTag();
        root.put("jobs", jobsTag);
        root.put("site", siteTag);
        Path file;
        CompoundTag back;
        try {
            file = Files.createTempFile("jeg-wave-persist", ".nbt");
            NbtIo.writeCompressed(root, file);
            back = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            Files.deleteIfExists(file);
        } catch (java.io.IOException e) {
            throw new AssertionError(tag + " disk round trip failed: " + e);
        }
        var savedJob = (CompoundTag) ((ListTag) back.get("jobs")).getFirst();
        check(savedJob.getIntOr("waveRemaining", -1) == remaining && savedJob.getLongOr("waveEnd", -1) == expiry
                && savedJob.getLongOr("waveNext", -1) == next, tag + " wave fields missing in saved NBT " + savedJob);
        var homesBefore = new java.util.HashMap<>(site.homes);
        var respondersBefore = new HashSet<>(site.responders);

        // Scenario 2: same saved state loaded after the original expiry: no spawn at all, expiry honoured.
        prepare(level, site, player, tag + " late");
        restore(level, site, data, back);
        int living = finalStand(level, site).size();
                repair.service(level, site, expiry);
        repair.service(level, site, expiry + 50);
        check(finalStand(level, site).size() == living, tag + " wave spawned after expiry");
        check(data.jobs.get(site.origin).waveRemaining == 0 && data.jobs.get(site.origin).lost, tag + " expiry not recorded");

        // Scenario 3: exhausted budget with a future expiry stays exhausted across a round trip.
        var exhausted = new Job(site.origin);
        exhausted.lost = true;
        exhausted.waveRemaining = 0;
        exhausted.waveNext = t0;
        exhausted.waveEnd = expiry + 1000;
        prepare(level, site, player, tag + " exhausted");
        install(level, site, data, roundTrip(exhausted));
        living = finalStand(level, site).size();
        for (int i = 0; i < 5; i++) repair.service(level, site, t0 + 20L * i);
        var ex = data.jobs.get(site.origin);
        check(finalStand(level, site).size() == living && ex.waveRemaining == 0 && ex.waveEnd == expiry + 1000 && ex.lost,
                tag + " exhausted job spawned or changed");

        // Scenario 4: expired budget (remaining > 0, end in the past) cannot spawn once loaded.
        var expired = new Job(site.origin);
        expired.lost = true;
        expired.waveRemaining = 7;
        expired.waveNext = t0 - 500;
        expired.waveEnd = t0 - 100;
        prepare(level, site, player, tag + " expired");
        install(level, site, data, roundTrip(expired));
        living = finalStand(level, site).size();
        repair.service(level, site, t0);
        check(finalStand(level, site).size() == living && data.jobs.get(site.origin).waveRemaining == 0, tag + " expired job spawned");

        // Scenario 5: old defeated save with no wave fields at all.
        var old = new Job(site.origin);
        old.lost = true;
        var oldTag = (CompoundTag) Job.CODEC.encodeStart(NbtOps.INSTANCE, old).getOrThrow();
        oldTag.remove("waveRemaining");
        oldTag.remove("waveNext");
        oldTag.remove("waveEnd");
        check(!oldTag.contains("waveRemaining") && !oldTag.contains("waveEnd"), "old save keys not removed");
        var list = new ListTag();
        list.add(oldTag);
        var oldBack = new CompoundTag();
        oldBack.put("jobs", list);
        oldBack.put("site", Site.CODEC.encodeStart(NbtOps.INSTANCE, site).getOrThrow());
        prepare(level, site, player, tag + " old save");
        install(level, site, data, oldBack);
        var oldJob = data.jobs.get(site.origin);
        check(oldJob.lost && oldJob.waveRemaining == 0 && oldJob.waveNext == 0 && oldJob.waveEnd == 0, tag + " old save fields");
        check(repair.defeated(site), tag + " old save not defeated");
        living = finalStand(level, site).size();
        int normalOld = normalGuards(level, site);
        int pillagers = level.getEntitiesOfClass(Pillager.class, site.bounds().inflate(96, 24, 96), Pillager::isAlive).size();
        for (int i = 0; i < 6; i++) repair.service(level, site, t0 + 1000 + 20L * i);
        check(finalStand(level, site).size() == living && level.getEntitiesOfClass(Pillager.class,
                site.bounds().inflate(96, 24, 96), Pillager::isAlive).size() == pillagers
                && normalGuards(level, site) == normalOld, tag + " old defeat spawned");
        check(data.jobs.get(site.origin).waveRemaining == 0 && repair.defeated(site), tag + " old defeat changed");

        // Scenario 1: restore, then only the remaining extras may spawn, before the original expiry.
        prepare(level, site, player, tag + " resume");
        spawnedBefore = 0;
        restore(level, site, data, back);
        var restoredJob = data.jobs.get(site.origin);
        check(restoredJob != job, tag + " restore did not replace the live job");
        check(restoredJob.waveRemaining == remaining && restoredJob.waveEnd == expiry && restoredJob.waveNext == next && restoredJob.lost,
                tag + " restored fields differ");
        check(site.homes.equals(homesBefore) && site.responders.equals(respondersBefore), tag + " homes/responders differ after restore");
        check(site.vacancies.equals(Set.of(posts.get(0), posts.get(1))), tag + " vacant posts lost: " + site.vacancies);
        int normalBefore = normalGuards(level, site);
        for (int i = 0; i < 40 && restoredJob.waveRemaining > 0; i++) repair.service(level, site, next + 10L * i);
        int extra = finalStand(level, site).size() - spawnedBefore;
        check(extra > 0 && extra <= remaining, tag + " spawned " + extra + " extras (positive control must spawn >0) with only " + remaining + " remaining");
        check(finalStand(level, site).size() <= total, tag + " exceeded the wave budget " + finalStand(level, site).size() + "/" + total);
        check(restoredJob.waveEnd == expiry, tag + " expiry was reset");
        check(normalGuards(level, site) == normalBefore, tag + " normal refill during resumed wave");
        check(site.responders.containsAll(respondersBefore), tag + " responders lost");
        check(site.vacancies.equals(Set.of(posts.get(0), posts.get(1))), tag + " vacancies refilled or lost after resume");
        System.out.println("WAVE PERSISTENCE " + tag + " resumed: remaining " + remaining + " -> " + restoredJob.waveRemaining + ", extras " + extra);
        wipe(level, site);
        player.setGameMode(GameType.CREATIVE);
        System.out.println("WAVE PERSISTENCE " + tag + " PASS");
    }

    // ------------------------------------------------------------ helpers

    private static CompoundTag roundTrip(Job job) {
        var list = new ListTag();
        list.add(Job.CODEC.encodeStart(NbtOps.INSTANCE, job).getOrThrow());
        var tag = new CompoundTag();
        tag.put("jobs", list);
        return tag;
    }

    private static void install(ServerLevel level, Site site, OutpostRepairData data, CompoundTag back) {
        var decoded = OutpostRepairData.CODEC.parse(NbtOps.INSTANCE, back.get("jobs")).getOrThrow();
        data.jobs.clear();
        data.jobs.putAll(decoded.jobs);
    }

    /** Replace the live job map and the live Site's persisted collections with freshly decoded copies. */
    private static void restore(ServerLevel level, Site site, OutpostRepairData data, CompoundTag back) {
        install(level, site, data, back);
        var decoded = Site.CODEC.parse(NbtOps.INSTANCE, back.get("site")).getOrThrow();
        check(decoded != site && decoded.origin.equals(site.origin), "site decode");
        site.homes.clear();
        site.homes.putAll(decoded.homes);
        site.vacancies.clear();
        site.vacancies.addAll(decoded.vacancies);
        site.responders.clear();
        site.responders.addAll(decoded.responders);
    }

    /** Discard every final-stand pillager and clear the live Site's response bookkeeping between scenarios. */
    private static void wipe(ServerLevel level, Site site) {
        for (var p : finalStand(level, site)) p.discard();
        OutpostFinalStand.reset(level, site);
    }

    private static List<Pillager> finalStand(ServerLevel level, Site site) {
        return level.getEntitiesOfClass(Pillager.class, site.bounds().inflate(96, 24, 96),
                p -> p.isAlive() && p.entityTags().contains(OutpostFinalStand.MARK));
    }

    private static int normalGuards(ServerLevel level, Site site) {
        return level.getEntitiesOfClass(Pillager.class, site.bounds().inflate(96, 24, 96),
                p -> p.isAlive() && !p.entityTags().contains(OutpostFinalStand.MARK)
                        && p.entityTags().contains(OutpostGuards.MARK)).size();
    }

    private static boolean hostileGuardExists(ServerLevel level, Site site, net.minecraft.server.level.ServerPlayer player) {
        var witness = net.minecraft.world.entity.EntityType.PILLAGER.create(level, net.minecraft.world.entity.EntitySpawnReason.STRUCTURE);
        witness.snapTo(site.center, 0, 0);
        return OutpostFinalStand.hostile(site, witness, player);
    }

    /** Clear the previous scenario's extras, then prove a spawn would be possible: Survival player, eligible actor, free posts. */
    private static void prepare(ServerLevel level, Site site, net.minecraft.server.level.ServerPlayer player, String label) {
        wipe(level, site);
        int free = 0;
        for (var home : OutpostGuards.posts(site)) if (OutpostGuards.freePost(level, home) || OutpostGuards.sparePost(level, home) != null) free++;
        String state = label + " [mode=" + player.gameMode() + " alive=" + player.isAlive() + " inRange=" + OutpostFinalStand.inRange(site, player)
                + " eligible=" + hostileGuardExists(level, site, player) + " freePosts=" + free + "/" + OutpostGuards.posts(site).size()
                + " canSpawn=" + OutpostGuards.canSpawn(level) + "]";
        check(player.gameMode() == GameType.SURVIVAL && hostileGuardExists(level, site, player) && free >= 4, state);
        System.out.println("WAVE PERSISTENCE opportunity " + state);
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
