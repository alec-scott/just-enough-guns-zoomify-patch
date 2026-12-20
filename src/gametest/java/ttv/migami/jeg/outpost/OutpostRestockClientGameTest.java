package ttv.migami.jeg.outpost;

import com.mojang.serialization.JsonOps;
import java.util.Map;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.outpost.OutpostSites.Site;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;

public final class OutpostRestockClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            var server = world.getServer();
            server.runCommand("gamemode creative @a");
            server.runCommand("difficulty peaceful");
            server.runCommand("gamerule spawn_mobs true");
            server.runOnServer(s -> {
                var level = s.overworld();
                OutpostRepairClientGameTest.place(level);
                for (var site : OutpostSites.get(level).all.values()) {
                    site.staffed = site.expandedRoster = true;
                }
            });
            context.waitTicks(60);
            server.runCommand("difficulty normal");
            server.runOnServer(s -> {
                var level = s.overworld();
                var sites = OutpostSites.get(level);
                check(sites.loaded.size() == 4, "four sites");
                for (var site : sites.loaded) exercise(level, site);
                System.out.println("RESTOCK PASS four sites, rotations, quiet gate, capture, loss and permanent defeat");
            });
        }
    }

    private static VehicleEntity vehicle(ServerLevel level, Site site, String key) {
        var id = site.assets.get(key);
        check(id != null && level.getEntity(id) instanceof VehicleEntity, key + " unavailable " + site.assets);
        return (VehicleEntity) level.getEntity(id);
    }

    private static void exercise(ServerLevel level, Site site) {
        var repair = OutpostRepair.get(level);
        var player = level.players().getFirst();
        boolean airfield = site.variant == Outposts.AIRFIELD;
        player.teleportTo(site.center.getX() + .5, site.center.getY() + 20, site.center.getZ() + .5);
        OutpostVehicles.tick(level, site, false);
        if (airfield) OutpostVehicles.armLookouts(level, site);
        if (airfield) {
            var eastTank = vehicle(level, site, "truck_east");
            check(eastTank.getType() == ModEntities.YX100.get()
                    && eastTank.position().distanceTo(site.at(56, 1, 28).getBottomCenter()) < .5
                    && vehicle(level, site, "truck_west").getType() == ModEntities.TRUCK.get(), "rotated tank pad");
            eastTank.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            var legacy = ModEntities.TRUCK.get().create(level, EntitySpawnReason.STRUCTURE);
            legacy.snapTo(site.at(56, 1, 28), 180 + site.rotation.ordinal() * 90F, 0);
            legacy.addTag("jeg_outpost_vehicle");
            check(level.addFreshEntity(legacy), "legacy FSV");
            OutpostSites.get(level).deployed(site, "truck_east", legacy.getUUID());
        }
        var original = Map.copyOf(site.assets);
        boolean field = site.variant == 1;
        check(field ? original.keySet().equals(java.util.Set.of("yx100", "sentry", "pickup_east", "pickup_west",
                        "flak_roof", "sentry_roof"))
                : airfield ? original.size() == 10 : original.size() == 4 && !original.containsKey("helipad_east"),
                "unexpected fleet " + original.keySet());
        var west = vehicle(level, site, "pickup_west");
        var east = vehicle(level, site, "pickup_east");
        east.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
        check(player.startRiding(west, true, true), "board pickup");
        player.stopRiding();
        check(site.lostAssets.isEmpty(), "brief mount or unload counted");
        var gun = vehicle(level, site, airfield ? "flak_west" : "sentry");
        check(player.startRiding(gun, true, true), "board gun");
        player.stopRiding();
        check(Boolean.TRUE.equals(site.lostAssets.get(gun.getUUID())), "gun handover");
        var mobile = airfield ? vehicle(level, site, "helipad_west") : west;
        check(player.startRiding(mobile, true, true), "driver");
        mobile.setPos(mobile.position().add(0, 12, 0));
        player.stopRiding();
        check(Boolean.TRUE.equals(site.lostAssets.get(mobile.getUUID()))
                && !mobile.entityTags().contains("jeg_outpost_vehicle"), "drive away");
        if (airfield) {
            var truck = vehicle(level, site, "truck_east");
            check(!OutpostDrivers.eligible(OutpostDrivers.EAST_TANK, truck)
                    && player.startRiding(truck, true, true), "legacy truck");
            OutpostVehicles.tick(level, site, false);
            check(player.getVehicle() == truck && truck == vehicle(level, site, "truck_east"), "occupied FSV replaced");
            truck.setPos(truck.position().add(0, 12, 0));
            player.stopRiding();
            check(Boolean.TRUE.equals(site.lostAssets.get(truck.getUUID())), "legacy FSV capture");
            var mi28 = vehicle(level, site, "helipad_east");
            check(mi28.vehicleDataId().getPath().equals("mi28")
                    && mi28.position().distanceTo(site.at(40, 1, -16).getBottomCenter()) <= 1.5, "rotated Mi-28 pad");
            mi28.discard();
            check(Boolean.FALSE.equals(site.lostAssets.get(mi28.getUUID())), "lost Mi-28");
        }
        var wreck = vehicle(level, site, "yx100");
        wreck.hurtServer(level, level.damageSources().generic(), 1000000F);
        check(wreck.isWrecked() && Boolean.FALSE.equals(site.lostAssets.get(wreck.getUUID())), "wreck");
        long deadline = level.getGameTime() + 6000;
        check(site.replaceAfter == deadline, "loss timer");
        site.replaceAfter = 1;
        OutpostReplacements.scan(level, site);
        check(site.replaceAfter == 1, "creative observer");
        player.setGameMode(GameType.SURVIVAL);
        OutpostReplacements.scan(level, site);
        check(site.replaceAfter == deadline, "intrusion");
        player.setGameMode(GameType.CREATIVE);
        site.replaceAfter = 1;
        site.readyAt = deadline;
        OutpostGuards.alert(level, site);
        check(site.replaceAfter == deadline, "bell during cooldown");
        site.replaceAfter = 1;
        level.removeBlock(site.at(24, 0, 27), false);
        check(site.replaceAfter == deadline, "block damage");
        var json = Site.CODEC.encodeStart(JsonOps.INSTANCE, site).getOrThrow().getAsJsonObject();
        var saved = Site.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        check(saved.assets.equals(original) && saved.lostAssets.equals(site.lostAssets) && saved.replaceAfter == deadline, "persist");
        json.remove("lostAssets");
        json.remove("replaceAfter");
        check(Site.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow().lostAssets.isEmpty(), "old save");
        repair.service(level, site, deadline - 1);
        check(original.equals(site.assets) && site.replaceAfter == deadline, "early spawn or repair reset");
        var overhead = site.at(40, 7, -16);
        if (airfield) {
            mobile.setPos(site.at(13, 1, -16).getBottomCenter());
            level.setBlockAndUpdate(overhead, Blocks.STONE.defaultBlockState());
        }
        repair.service(level, site, deadline);
        if (airfield) {
            var freshTank = vehicle(level, site, "truck_east");
            check(freshTank.getType() == ModEntities.YX100.get() && freshTank.vehicleWeaponSlotAmmo(0) > 0
                    && freshTank.vehicleEnergy() == freshTank.maxVehicleEnergy()
                    && level.getEntity(original.get("truck_east")) instanceof VehicleEntity captured && captured.isAlive()
                    && !captured.entityTags().contains("jeg_outpost_vehicle")
                    && original.get("truck_west").equals(site.assets.get("truck_west"))
                    && !freshTank.getUUID().equals(site.assets.get("yx100")), "safe east upgrade");
            check(original.get("helipad_east").equals(site.assets.get("helipad_east"))
                    && level.getBlockState(overhead).is(Blocks.STONE), "obstructed pad");
            check(original.get("helipad_west").equals(site.assets.get("helipad_west")) && mobile.isAlive(),
                    "spawned on captured helicopter");
            mobile.setPos(mobile.position().add(0, 12, 0));
            level.removeBlock(overhead, false);
            repair.service(level, site, deadline + 20);
            for (String key : new String[]{"helipad_west", "helipad_east"}) {
                var fresh = vehicle(level, site, key);
                check(!original.get(key).equals(fresh.getUUID()) && fresh.vehicleEnergy() == fresh.maxVehicleEnergy()
                        && fresh.vehicleDataId().getPath().equals(key.equals("helipad_west") ? "ah6" : "mi28"),
                        "replacement " + key);
            }
        }
        check(wreck.isRemoved() && vehicle(level, site, "yx100").getType() == wreck.getType()
                && !original.get("yx100").equals(site.assets.get("yx100")), "wreck pad " + site.variant);
        check(gun.isAlive() && mobile.isAlive() && site.lostAssets.size() == 1
                && site.lostAssets.containsKey(gun.getUUID()), "capture protection " + site.lostAssets);
        gun.setPos(gun.position().add(0, 16, 0));
        player.teleportTo(site.center.getX(), site.center.getY() + 20, site.center.getZ());
        repair.service(level, site, deadline + 40);
        check(site.lostAssets.isEmpty() && gun.isAlive()
                && east.getUUID().equals(site.assets.get("pickup_east")), "retry and unload");
        var stable = Map.copyOf(site.assets);
        repair.service(level, site, deadline + 100);
        check(stable.equals(site.assets), "duplicate");
        if (field) for (String key : new String[]{"flak_roof", "sentry_roof"}) {
            check(original.get(key).equals(vehicle(level, site, key).getUUID()), "untouched roof " + key);
        }
        vehicle(level, site, "yx100").discard();
        check(site.lostAssets.size() == 1, "destroyed replacement");
        for (int x = 22; x <= 26; x++) for (int z = 5; z <= 9; z++) level.removeBlock(site.at(x, 10, z), false);
        level.setBlockAndUpdate(site.at(24, 10, 8), Blocks.OCHRE_FROGLIGHT.defaultBlockState());
        repair.service(level, site, deadline + 7000);
        check(repair.defeated(site) && stable.equals(site.assets), "permanent defeat");
        System.out.println("RESTOCK " + site.variant + " " + site.rotation + " slots " + stable.keySet());
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
