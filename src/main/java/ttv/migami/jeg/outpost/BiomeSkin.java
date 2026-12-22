package ttv.migami.jeg.outpost;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import ttv.migami.jeg.outpost.OutpostSites.Site;

final class BiomeSkin {
    private record Layer(BlockState baseline, long salt, int scale, Map<OutpostRegion, BlockState[]> choices) {
        BlockState choose(OutpostProfile profile, int index) {
            var palette = choices.get(profile.region());
            if (palette == null) return baseline;
            long key = profile.seed() ^ salt;
            long fine = OutpostGeneration.mix(key ^ index);
            // Coherent material patches with occasional individual worn blocks.
            int group = pack((index & 127) / scale, (index >> 14) / scale, (index >> 7 & 127) / scale);
            long hash = (fine & 7) == 0 ? fine : OutpostGeneration.mix(key ^ group ^ 0xa53c91L);
            return palette[(int) Long.remainderUnsigned(hash, palette.length)];
        }
    }

    private static final Map<Integer, Map<Integer, Layer>> FAMILIES = load();

    private BiomeSkin() {}

    private static int pack(int x, int y, int z) {
        return y << 14 | z << 7 | x;
    }

    private static BlockState state(String name) {
        var block = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(name));
        if (block == null || block == Blocks.AIR || block.defaultBlockState().hasBlockEntity())
            throw new IllegalArgumentException("Invalid yard material " + name);
        return block.defaultBlockState();
    }

    private static Layer layer(int variant, String token, JsonObject spec, JsonObject regions) {
        var choices = new EnumMap<OutpostRegion, BlockState[]>(OutpostRegion.class);
        for (var region : OutpostRegion.values()) {
            var palette = regions.getAsJsonObject(region.name());
            if (!palette.has(token)) continue;
            var states = new ArrayList<BlockState>();
            for (var entry : palette.getAsJsonObject(token).entrySet()) {
                var candidate = state(entry.getKey());
                int weight = entry.getValue().getAsInt();
                for (int i = 0; i < weight; i++) states.add(candidate);
            }
            choices.put(region, states.toArray(BlockState[]::new));
        }
        long salt = (long) variant << 40 | (long) token.charAt(0) << 32;
        return new Layer(state(spec.get("baseline").getAsString()), salt, spec.get("scale").getAsInt(), choices);
    }

    private static Map<Integer, Map<Integer, Layer>> load() {
        var result = new LinkedHashMap<Integer, Map<Integer, Layer>>();
        var stream = BiomeSkin.class.getResourceAsStream("/resourcepacks/outposts/data/jeg/biome_skin.json");
        try (var reader = new InputStreamReader(Objects.requireNonNull(stream), StandardCharsets.UTF_8)) {
            var data = JsonParser.parseReader(reader).getAsJsonObject();
            for (int variant = 1; variant <= Outposts.STOCKADE; variant++) {
                var cells = new LinkedHashMap<Integer, Layer>();
                var family = data.getAsJsonObject("families").getAsJsonObject(Outposts.variantName(variant));
                for (var entry : family.entrySet()) {
                    var spec = entry.getValue().getAsJsonObject();
                    var layer = layer(variant, entry.getKey(), spec, data.getAsJsonObject("regions"));
                    for (var pos : spec.getAsJsonArray("positions"))
                        cells.put(pos.getAsInt(), layer);
                }
                result.put(variant, cells);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return result;
    }

    static BlockState remap(Site site, int x, int y, int z, BlockState template) {
        if (site.profile.version() != 3) return template;
        var family = FAMILIES.get(site.variant);
        int width = site.variant == Outposts.AIRFIELD ? 80 : 48;
        if (family == null || x < 0 || x >= width || y < 0 || y >= 25 || z < 0 || z >= width) return template;
        int index = pack(x, y, z);
        var layer = family.get(index);
        return layer == null || template != layer.baseline() ? template : layer.choose(site.profile, index);
    }

    static boolean apply(ServerLevel level, Site site) {
        if (!site.decorPending || site.profile.version() != 3) return true;
        var family = FAMILIES.get(site.variant);
        if (family == null) return true;
        boolean airfield = site.variant == Outposts.AIRFIELD;
        int dx = airfield ? 16 : 0, dz = airfield ? 32 : 0, span = airfield ? 79 : 47;
        var a = site.at(-dx, 0, -dz);
        var b = site.at(span - dx, 0, span - dz);
        if (!level.hasChunksAt(Math.min(a.getX(), b.getX()), Math.min(a.getZ(), b.getZ()),
                Math.max(a.getX(), b.getX()), Math.max(a.getZ(), b.getZ()))) return false;
        for (var entry : family.entrySet()) {
            int index = entry.getKey();
            var layer = entry.getValue();
            var replacement = layer.choose(site.profile, index);
            if (replacement == layer.baseline()) continue;
            var pos = site.at((index & 127) - dx, index >> 14, (index >> 7 & 127) - dz);
            if (level.getBlockState(pos) != layer.baseline()) continue;
            if ((replacement.is(Blocks.SNOW_BLOCK) || replacement.getBlock() instanceof FallingBlock)
                    && !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) continue;
            level.setBlock(pos, replacement, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
        return true;
    }
}
