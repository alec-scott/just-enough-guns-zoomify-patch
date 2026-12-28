package ttv.migami.jeg.client;

import com.geckolib.animation.state.AnimationTest;
import com.geckolib.renderer.GeoItemRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import ttv.migami.jeg.client.handler.AimingHandler;
import ttv.migami.jeg.client.render.gun.AnimatedGunRenderer;
import ttv.migami.jeg.item.AnimatedGunItem;
import ttv.migami.jeg.item.GunClientAccess;

final class GunClientAccessImpl implements GunClientAccess {
    @Override
    public Player player() {
        return Minecraft.getInstance().player;
    }

    @Override
    public boolean isAttackKeyDown() {
        return Minecraft.getInstance().options.keyAttack.isDown();
    }

    @Override
    public boolean isFirstPersonCamera() {
        return Minecraft.getInstance().options.getCameraType().isFirstPerson();
    }

    @Override
    public boolean isAiming() {
        return AimingHandler.get().isAiming();
    }

    @Override
    public void onClientShot() {
        GunRecoilHandler.suppressSprintPose();
    }

    @Override
    public ItemStack renderedStack(AnimationTest<AnimatedGunItem> test) {
        return test.getDataOrDefault(AnimatedGunRenderer.ITEM_STACK, ItemStack.EMPTY);
    }

    @Override
    public GeoItemRenderer<?> createRenderer() {
        return new AnimatedGunRenderer();
    }
}
