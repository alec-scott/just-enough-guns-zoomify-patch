package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.vehicle.data.subdata.OBBInfo.Effect;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.vehicle.util.VehicleWeaponStats;

public class AircraftPartDamageClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            world.getServer().runCommand("gamemode survival @a");
            world.getServer().runOnServer(server -> {
                var level = server.overworld();
                var player = server.getPlayerList().getPlayers().getFirst();
                var heli = ModEntities.AH6.get().create(level, EntitySpawnReason.COMMAND);
                heli.snapTo(0, 90, 0, 37F, 12F);
                heli.setRoll(21F);
                Vec3 tail = at(heli, .38, 2.1, -6.15);
                Vec3 hub = at(heli, 0, 3.3, -.5);
                hit(level, heli, tail, 21);
                hit(level, heli, hub, 23);
                check(heli.brokenPartMask() == 0, "early rotor loss");
                hit(level, heli, tail, 2);
                check(heli.partAuthority(Effect.YAW) == .55F && heli.partAuthority(Effect.LIFT) == 1F, "tail at 23");
                hit(level, heli, hub, 12);
                check(heli.partAuthority(Effect.LIFT) == .42F, "main rotor at 35");
                var out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, server.registryAccess());
                heli.saveWithoutId(out);
                var restored = ModEntities.AH6.get().create(level, EntitySpawnReason.LOAD);
                restored.load(TagValueInput.create(ProblemReporter.DISCARDING, server.registryAccess(), out.buildResult()));
                check(restored.brokenPartMask() == 3, "reload");
                var kits = new ItemStack(ModItems.REPAIR_KIT.get(), 2);
                player.setItemInHand(InteractionHand.MAIN_HAND, kits);
                restored.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO);
                check(kits.getCount() == 1 && restored.brokenPartMask() == 0
                        && restored.partAuthority(Effect.YAW) == 1 && restored.partAuthority(Effect.LIFT) == 1, "kit");
                var jet = ModEntities.A10.get().create(level, EntitySpawnReason.COMMAND);
                jet.snapTo(10, 100, 5, 73F, -15F);
                jet.setRoll(43F);
                Vec3 wing = jet.clipHitbox(at(jet, 7, 5, -.8), at(jet, 7, 0, -.8), .05);
                check(wing != null, "banked wing clip");
                var burst = new BulletEntity(level, player, VehicleWeaponStats.get(Reference.id("vehicle_hpj11_ciws")),
                        new Vec3(0, 0, 1), 40F);
                burst.setAirburstAfter(1);
                burst.setPos(wing);
                check(jet.hurtServer(level, level.damageSources().thrown(burst, player), 40F)
                        && jet.vehicleHealth() < jet.maxVehicleHealth() && jet.brokenPartMask() == 0, "hull-only burst");
                hit(level, jet, wing, 28);
                check(jet.brokenPartMask() == 0, "no residual wing wear from burst");
                hit(level, jet, wing, 2);
                check(jet.brokenPartMask() == 1 && jet.partAuthority(Effect.ROLL) == .72F, "left aileron at 30");
                hit(level, jet, at(jet, -7, 2.4, -.8), 30);
                check(jet.partAuthority(Effect.ROLL) == .72F * .72F, "independent ailerons");
                Vec3 engine = at(jet, 1.6, 3.35, -3.4);
                hit(level, jet, engine, 61);
                check(jet.partAuthority(Effect.THRUST) == 1, "early engine loss");
                hit(level, jet, engine, 2);
                check(jet.partAuthority(Effect.THRUST) == .62F, "engine at 63");
                hit(level, jet, at(jet, 0, 2.4, -7), 49);
                check(jet.partAuthority(Effect.PITCH) == .55F, "elevators at 49");
                check(jet.repairWithTool(1, .5F) && jet.brokenPartMask() == 0
                        && jet.partAuthority(Effect.THRUST) == 1 && jet.partAuthority(Effect.ROLL) == 1, "tool");
                LoggerFactory.getLogger("jeg-gametest").info("AIRCRAFT PARTS PASS rotor=35 tail=23 roll=30 pitch=49 thrust=63 kit tool reload hull-only");
            });
        }
    }

    private static Vec3 at(VehicleEntity vehicle, double x, double y, double z) {
        return vehicle.position().add(vehicle.vehiclePoseOffset(x, y, z, 1F));
    }

    private static void hit(ServerLevel level, VehicleEntity vehicle, Vec3 point, float amount) {
        check(vehicle.hurtServer(level, new DamageSource(level.damageSources().generic().typeHolder(), point), amount),
                "hit rejected at " + point);
    }

    private static void check(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }
}
