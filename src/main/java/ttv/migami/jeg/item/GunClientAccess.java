package ttv.migami.jeg.item;

import com.geckolib.animation.state.AnimationTest;
import com.geckolib.renderer.GeoItemRenderer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/** What gun animations need from the client. The client installs its own; a dedicated server keeps {@link #NONE}. */
public interface GunClientAccess {
    GunClientAccess NONE = new GunClientAccess() {};

    @Nullable
    default Player player() {
        return null;
    }

    default boolean isAttackKeyDown() {
        return false;
    }

    default boolean isFirstPersonCamera() {
        return false;
    }

    default boolean isAiming() {
        return false;
    }

    default void onClientShot() {
    }

    default ItemStack renderedStack(AnimationTest<AnimatedGunItem> test) {
        return ItemStack.EMPTY;
    }

    default GeoItemRenderer<?> createRenderer() {
        throw new IllegalStateException("Gun renderers exist only on the client");
    }
}
