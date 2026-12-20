package ttv.migami.jeg.outpost;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Rotation;

record OutpostProfile(int version, long seed, OutpostRegion region, int relief, boolean dry,
                      Optional<Battery> battery) {
    static final OutpostProfile LEGACY = new OutpostProfile(0, 0, OutpostRegion.OTHER, 0, false, Optional.empty());

    record Battery(BlockPos origin, Rotation rotation) {
        static final Codec<Battery> CODEC = RecordCodecBuilder.create(i -> i.group(
                BlockPos.CODEC.fieldOf("origin").forGetter(Battery::origin),
                Rotation.CODEC.fieldOf("rotation").forGetter(Battery::rotation)
        ).apply(i, Battery::new));

        net.minecraft.world.phys.AABB bounds() {
            return net.minecraft.world.phys.AABB.encapsulatingFullBlocks(origin, at(10, 11, 20));
        }

        BlockPos at(int x, int y, int z) {
            return origin.offset(new BlockPos(x, y, z).rotate(rotation));
        }
    }

    static final Codec<OutpostProfile> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("version").forGetter(OutpostProfile::version),
            Codec.LONG.fieldOf("seed").forGetter(OutpostProfile::seed),
            Codec.STRING.xmap(OutpostRegion::valueOf, OutpostRegion::name).fieldOf("region").forGetter(OutpostProfile::region),
            Codec.INT.fieldOf("relief").forGetter(OutpostProfile::relief),
            Codec.BOOL.fieldOf("dry").forGetter(OutpostProfile::dry),
            Battery.CODEC.optionalFieldOf("battery").forGetter(OutpostProfile::battery)
    ).apply(i, OutpostProfile::new));

    int pick(long salt, int count) {
        return Math.floorMod(OutpostGeneration.mix(seed ^ salt), count);
    }

    int family() {
        int roll = pick(1, 100);
        if (dry && relief <= 5 && pick(2, 100) < 30) return Outposts.AIRFIELD;
        return switch (region) {
            case SNOW -> roll < 55 ? Outposts.POLAR : roll < 85 ? 3 : 1;
            case TAIGA -> roll < 45 ? 1 : roll < 70 ? Outposts.POLAR : 3;
            case DESERT, BADLANDS -> roll < 45 ? Outposts.KASBAH : roll < 85 ? 2 : 1;
            case SAVANNA -> roll < 40 ? Outposts.STOCKADE : roll < 75 ? 2 : 1;
            case MOUNTAIN -> roll < 70 ? 3 : roll < 85 ? Outposts.POLAR : 1;
            case CHERRY, MEADOW -> roll < 55 ? 1 : roll < 85 ? 3 : Outposts.STOCKADE;
            case FOREST, JUNGLE -> roll < 75 ? 1 : Outposts.STOCKADE;
            default -> roll < 45 ? 1 : roll < 70 ? Outposts.STOCKADE : roll < 85 ? 2 : 3;
        };
    }
}
