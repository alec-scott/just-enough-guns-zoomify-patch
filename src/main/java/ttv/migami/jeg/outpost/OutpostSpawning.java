package ttv.migami.jeg.outpost;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import ttv.migami.jeg.outpost.OutpostSites.Site;

public final class OutpostSpawning {
    private static final int CELL_SHIFT = 7;
    private static final int MAX_REACH = 56;
    private static final Map<OutpostSites, OutpostSpawning> INDEXES = new WeakHashMap<>();
    private final Long2ObjectOpenHashMap<List<Site>> cells = new Long2ObjectOpenHashMap<>();
    private int size;

    private OutpostSpawning() {}

    public static boolean suppressed(ServerLevel level, BlockPos pos) {
        var repair = OutpostRepair.get(level);
        if (repair == null || !level.getServer().isSameThread() || !Outposts.enabled(level)) return false;
        var sites = OutpostSites.get(level);
        var candidates = index(sites).cells.get(ChunkPos.pack(pos.getX() >> CELL_SHIFT, pos.getZ() >> CELL_SHIFT));
        if (candidates == null) return false;
        for (var site : candidates) {
            if (site.variant > 0 && repair.defeated(site) && OutpostUpgrade.hold(level, site) == null
                    && (site.bounds().contains(pos.getCenter())
                    || site.profile.battery().filter(b -> b.bounds().contains(pos.getCenter())).isPresent())) return true;
        }
        return false;
    }

    private static synchronized OutpostSpawning index(OutpostSites sites) {
        var index = INDEXES.computeIfAbsent(sites, ignored -> new OutpostSpawning());
        // Registration is append-only. A conversion can change the variant in place, so
        // index every possible yard (the furthest airfield edge is 56 blocks from centre).
        if (index.size != sites.all.size()) {
            index.cells.clear();
            for (var site : sites.all.values()) {
                site.profile.battery().ifPresent(b -> {
                    var area = b.bounds();
                    for (int i = (int) area.minX >> CELL_SHIFT; i <= ((int) area.maxX - 1) >> CELL_SHIFT; i++) {
                        for (int j = (int) area.minZ >> CELL_SHIFT; j <= ((int) area.maxZ - 1) >> CELL_SHIFT; j++)
                            index.cells.computeIfAbsent(ChunkPos.pack(i, j), key -> new ArrayList<>()).add(site);
                    }
                });
                int x = site.center.getX();
                int z = site.center.getZ();
                for (int i = (x - MAX_REACH) >> CELL_SHIFT; i <= (x + MAX_REACH) >> CELL_SHIFT; i++) {
                    for (int j = (z - MAX_REACH) >> CELL_SHIFT; j <= (z + MAX_REACH) >> CELL_SHIFT; j++) {
                        index.cells.computeIfAbsent(ChunkPos.pack(i, j), key -> new ArrayList<>()).add(site);
                    }
                }
            }
            index.size = sites.all.size();
        }
        return index;
    }
}
