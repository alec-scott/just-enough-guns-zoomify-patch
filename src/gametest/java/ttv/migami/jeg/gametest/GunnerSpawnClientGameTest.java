package ttv.migami.jeg.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import ttv.migami.jeg.event.GunEvents;
import ttv.migami.jeg.faction.GunnerMobSpawner;
import ttv.migami.jeg.init.ModItems;
import ttv.migami.jeg.item.GunItem;

public final class GunnerSpawnClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            world.getServer().runCommand("gamemode survival @a");
            world.getServer().runOnServer(server -> {
                var level = server.overworld();
                var player = server.getPlayerList().getPlayers().getFirst();
                var parent = EntityType.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
                parent.snapTo(player.position().add(0, 2, 0));
                var hand = InteractionHand.MAIN_HAND;
                player.setItemInHand(hand, new ItemStack(ModItems.GUNNER_SKELETON_SPAWN_EGG.get(), 2));
                player.interactOn(parent, hand, Vec3.ZERO);
                if (player.getItemInHand(hand).getCount() != 2) {
                    throw new AssertionError("Mismatched gunner egg consumed");
                }

                player.setItemInHand(hand, new ItemStack(ModItems.GUNNER_ZOMBIE_SPAWN_EGG.get(), 2));
                player.interactOn(parent, hand, Vec3.ZERO);
                var children = level.getEntitiesOfClass(Zombie.class, parent.getBoundingBox().inflate(0.1),
                        mob -> mob != parent && mob.position().distanceToSqr(parent.position()) < 0.01);
                if (children.size() != 1 || player.getItemInHand(hand).getCount() != 1) {
                    throw new AssertionError("Expected one zombie and one remaining egg");
                }
                Zombie child = children.getFirst();
                if (child.isBaby() || !child.entityTags().contains(GunEvents.JEG_GUNNER_TAG)
                        || !(child.getMainHandItem().getItem() instanceof GunItem)
                        || !GunnerMobSpawner.hasGunAttackGoal(child)) {
                    throw new AssertionError("Expected an adult gunner with an active gun goal");
                }
            });
        }
    }
}
