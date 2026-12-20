package ttv.migami.jeg.outpost;

import java.util.List;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.DyeColor;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

/**
 * A yard's parked fleet. The bays take pickups and the pad takes the heavier vehicle. Every type here has a working
 * outpost driver (OutpostResponse, OutpostDrivers); none is decorative. Legacy sites keep their original table.
 */
record OutpostFleet(EntityType<? extends VehicleEntity> west, EntityType<? extends VehicleEntity> east,
                    EntityType<? extends VehicleEntity> pad, DyeColor primary, DyeColor secondary) {
    private static final long FLEET_SALT = 0x464C4545544C4CL;
    private static final long PAINT_SALT = 0x5041494E54L;

    private enum Type { HMG, TOW, ROCKET, TRUCK, LAV150, LAV25, LAVAD, YX100 }

    private record Row(Type west, Type east, Type pad) {}

    static OutpostFleet of(Site site, OutpostRegion legacyRegion) {
        if (site.profile.version() == 0) return legacy(legacyRegion);
        var profile = site.profile;
        var rows = rows(profile.region(), site.variant);
        var row = rows.get(profile.pick(FLEET_SALT, rows.size()));
        var paints = paints(profile.region(), site.variant);
        var paint = paints.get(profile.pick(PAINT_SALT, paints.size()));
        return new OutpostFleet(type(row.west), type(row.east), type(row.pad), paint[0], paint[1]);
    }

    private static List<Row> rows(OutpostRegion region, int family) {
        // Guerrilla camps run technicals and light wheels, never the tank.
        if (family == 1 || family == Outposts.STOCKADE) return switch (region) {
            case FOREST, JUNGLE, TAIGA -> List.of(new Row(Type.HMG, Type.ROCKET, Type.TRUCK),
                    new Row(Type.ROCKET, Type.HMG, Type.LAV150), new Row(Type.HMG, Type.TOW, Type.TRUCK));
            case DESERT, BADLANDS, SAVANNA -> List.of(new Row(Type.ROCKET, Type.HMG, Type.TRUCK),
                    new Row(Type.HMG, Type.HMG, Type.LAV150), new Row(Type.TOW, Type.ROCKET, Type.TRUCK));
            default -> List.of(new Row(Type.HMG, Type.TOW, Type.LAV150), new Row(Type.ROCKET, Type.HMG, Type.TRUCK),
                    new Row(Type.TOW, Type.HMG, Type.LAV150));
        };
        if (family == Outposts.POLAR) return List.of(new Row(Type.HMG, Type.TOW, Type.YX100),
                new Row(Type.TOW, Type.HMG, Type.LAVAD), new Row(Type.HMG, Type.ROCKET, Type.LAV25));
        if (family == Outposts.KASBAH) return List.of(new Row(Type.TOW, Type.ROCKET, Type.LAV150),
                new Row(Type.ROCKET, Type.HMG, Type.LAV25), new Row(Type.HMG, Type.TOW, Type.LAVAD));
        // Depots hold the heavier armour; highland posts favour anti-tank and air defence.
        boolean depot = family == 2;
        return switch (region) {
            case SNOW -> List.of(new Row(Type.HMG, Type.TOW, Type.YX100), new Row(Type.TOW, Type.HMG, Type.LAVAD),
                    new Row(Type.ROCKET, Type.TOW, depot ? Type.LAV25 : Type.LAV150));
            case DESERT, BADLANDS -> List.of(new Row(Type.TOW, Type.ROCKET, Type.LAV150),
                    new Row(Type.HMG, Type.ROCKET, depot ? Type.YX100 : Type.LAV25), new Row(Type.ROCKET, Type.TOW, Type.LAVAD));
            case SAVANNA -> List.of(new Row(Type.ROCKET, Type.HMG, Type.LAV150), new Row(Type.HMG, Type.TOW, Type.LAV25),
                    new Row(Type.TOW, Type.ROCKET, depot ? Type.YX100 : Type.TRUCK));
            case TAIGA, FOREST, JUNGLE -> List.of(new Row(Type.ROCKET, Type.TOW, Type.LAV25),
                    new Row(Type.HMG, Type.ROCKET, depot ? Type.YX100 : Type.LAV150), new Row(Type.TOW, Type.HMG, Type.LAVAD));
            case MOUNTAIN, MEADOW, CHERRY -> List.of(new Row(Type.TOW, Type.ROCKET, Type.LAV25),
                    new Row(Type.HMG, Type.TOW, Type.LAVAD), new Row(Type.ROCKET, Type.HMG, depot ? Type.YX100 : Type.LAV150));
            default -> List.of(new Row(Type.TOW, Type.HMG, Type.LAV150), new Row(Type.HMG, Type.ROCKET, Type.LAV25),
                    new Row(Type.ROCKET, Type.TOW, depot ? Type.YX100 : Type.LAVAD));
        };
    }

    private static List<DyeColor[]> paints(OutpostRegion region, int family) {
        if (family == Outposts.POLAR || region == OutpostRegion.SNOW) return List.of(
                new DyeColor[]{DyeColor.WHITE, DyeColor.LIGHT_GRAY}, new DyeColor[]{DyeColor.WHITE, DyeColor.GRAY});
        if (family == Outposts.KASBAH) return List.of(
                new DyeColor[]{DyeColor.YELLOW, DyeColor.BROWN}, new DyeColor[]{DyeColor.ORANGE, DyeColor.BROWN});
        return switch (region) {
            case DESERT, BADLANDS -> List.of(new DyeColor[]{DyeColor.YELLOW, DyeColor.BROWN},
                    new DyeColor[]{DyeColor.ORANGE, DyeColor.LIGHT_GRAY});
            case SAVANNA -> List.of(new DyeColor[]{DyeColor.ORANGE, DyeColor.GREEN},
                    new DyeColor[]{DyeColor.BROWN, DyeColor.YELLOW});
            case TAIGA, FOREST, JUNGLE -> List.of(new DyeColor[]{DyeColor.GREEN, DyeColor.BROWN},
                    new DyeColor[]{DyeColor.GREEN, DyeColor.BLACK}, new DyeColor[]{DyeColor.BROWN, DyeColor.GREEN});
            case MOUNTAIN -> List.of(new DyeColor[]{DyeColor.GRAY, DyeColor.LIGHT_GRAY},
                    new DyeColor[]{DyeColor.LIGHT_GRAY, DyeColor.GREEN});
            default -> List.of(new DyeColor[]{DyeColor.GREEN, DyeColor.LIGHT_GRAY},
                    new DyeColor[]{DyeColor.BROWN, DyeColor.GREEN}, new DyeColor[]{DyeColor.GRAY, DyeColor.GREEN});
        };
    }

    private static EntityType<? extends VehicleEntity> type(Type type) {
        return switch (type) {
            case HMG -> ModEntities.PICKUP_HMG.get();
            case TOW -> ModEntities.PICKUP_TOW.get();
            case ROCKET -> ModEntities.PICKUP_ROCKET.get();
            case TRUCK -> ModEntities.TRUCK.get();
            case LAV150 -> ModEntities.LAV150.get();
            case LAV25 -> ModEntities.LAV25.get();
            case LAVAD -> ModEntities.LAVAD.get();
            case YX100 -> ModEntities.YX100.get();
        };
    }

    private static OutpostFleet legacy(OutpostRegion region) {
        var hmg = ModEntities.PICKUP_HMG.get();
        var tow = ModEntities.PICKUP_TOW.get();
        var rocket = ModEntities.PICKUP_ROCKET.get();
        var truck = ModEntities.TRUCK.get();
        var lav150 = ModEntities.LAV150.get();
        var lav25 = ModEntities.LAV25.get();
        var lavAd = ModEntities.LAVAD.get();
        return switch (region) {
            case SNOW -> new OutpostFleet(hmg, tow, ModEntities.YX100.get(), DyeColor.LIGHT_BLUE, DyeColor.BLUE);
            case DESERT -> new OutpostFleet(tow, rocket, lav150, DyeColor.YELLOW, DyeColor.BROWN);
            case BADLANDS -> new OutpostFleet(hmg, rocket, truck, DyeColor.RED, DyeColor.LIGHT_GRAY);
            case SAVANNA -> new OutpostFleet(rocket, hmg, truck, DyeColor.ORANGE, DyeColor.GREEN);
            case TAIGA -> new OutpostFleet(rocket, tow, truck, DyeColor.GREEN, DyeColor.LIGHT_GRAY);
            case CHERRY -> new OutpostFleet(tow, hmg, lavAd, DyeColor.PINK, DyeColor.PURPLE);
            case MEADOW -> new OutpostFleet(hmg, tow, lav150, DyeColor.LIME, DyeColor.PURPLE);
            case MOUNTAIN -> new OutpostFleet(tow, rocket, lav25, DyeColor.GRAY, DyeColor.LIGHT_GRAY);
            case FOREST -> new OutpostFleet(rocket, hmg, lav25, DyeColor.GREEN, DyeColor.YELLOW);
            case JUNGLE -> new OutpostFleet(hmg, tow, lav25, DyeColor.LIME, DyeColor.BLACK);
            case PLAINS -> new OutpostFleet(tow, hmg, lav150, DyeColor.BLUE, DyeColor.LIGHT_GRAY);
            case OTHER -> new OutpostFleet(hmg, rocket, lavAd, DyeColor.CYAN, DyeColor.ORANGE);
        };
    }
}
