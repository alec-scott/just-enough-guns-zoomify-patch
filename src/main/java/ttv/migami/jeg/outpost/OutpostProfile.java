package ttv.migami.jeg.outpost;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.AABB;

record OutpostProfile(int version, long seed, OutpostRegion region, int relief, boolean dry,
                      Optional<Battery> battery) {
    static final int CURRENT = 3;
    static final OutpostProfile LEGACY = new OutpostProfile(0, 0, OutpostRegion.OTHER, 0, false, Optional.empty());

    record Battery(BlockPos origin, Rotation rotation, Optional<Identifier> template) {
        static final Codec<Battery> CODEC = RecordCodecBuilder.create(i -> i.group(
                BlockPos.CODEC.fieldOf("origin").forGetter(Battery::origin),
                Rotation.CODEC.fieldOf("rotation").forGetter(Battery::rotation),
                Identifier.CODEC.optionalFieldOf("template").forGetter(Battery::template)
        ).apply(i, Battery::new));

        Battery(BlockPos origin, Rotation rotation) {
            this(origin, rotation, Optional.empty());
        }

        Battery(BlockPos origin, Rotation rotation, Identifier template) {
            this(origin, rotation, Optional.of(template));
        }

        Optional<CoastalBatteryLayout> layout(int version) {
            if (template.isPresent()) return CoastalBatteryLayout.find(template.get());
            return switch (version) {
                case 1 -> Optional.of(CoastalBatteryLayout.LEGACY);
                case 2 -> Optional.of(CoastalBatteryLayout.REGIONAL);
                default -> Optional.empty();
            };
        }

        BlockPos at(int x, int y, int z) {
            return at(new BlockPos(x, y, z));
        }

        BlockPos at(BlockPos local) {
            return origin.offset(local.rotate(rotation));
        }
    }

    Optional<CoastalBatteryLayout> batteryLayout() {
        return battery.flatMap(piece -> piece.layout(version));
    }

    Optional<BlockPos> batteryGuardHome() {
        return batteryLayout().map(layout -> battery.orElseThrow().at(layout.guardHome()));
    }

    Optional<AABB> batteryBounds() {
        return batteryLayout().map(layout -> {
            Battery piece = battery.orElseThrow();
            return AABB.of(layout.bounds(piece.origin(), piece.rotation()));
        });
    }

    boolean batteryInRange(BlockPos pos, double range) {
        return batteryLayout().stream().flatMap(layout -> layout.mounts().stream())
                .anyMatch(mount -> battery.orElseThrow().at(mount.position()).closerThan(pos, range));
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
