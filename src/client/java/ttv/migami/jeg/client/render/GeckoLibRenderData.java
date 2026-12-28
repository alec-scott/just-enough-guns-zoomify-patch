package ttv.migami.jeg.client.render;

import com.geckolib.constant.dataticket.DataTicket;
import java.lang.reflect.Field;
import java.util.Map;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;

/**
 * The data map GeckoLib mixes into vanilla's render states. A state that implements GeoRenderState must return that exact
 * map: with one of its own, GeckoLib would write to one and read from the other, and crash on the missing animation manager.
 */
public final class GeckoLibRenderData {
    private GeckoLibRenderData() {}

    @SuppressWarnings("unchecked")
    public static Map<DataTicket<?>, Object> of(EntityRenderState state) {
        try {
            return (Map<DataTicket<?>, Object>) OfEntity.FIELD.get(state);
        } catch (IllegalAccessException e) {
            throw new RuntimeException("Failed to access GeckoLib render-state data map", e);
        }
    }

    @SuppressWarnings("unchecked")
    public static Map<DataTicket<?>, Object> of(BlockEntityRenderState state) {
        try {
            return (Map<DataTicket<?>, Object>) OfBlockEntity.FIELD.get(state);
        } catch (IllegalAccessException e) {
            throw new RuntimeException("Failed to access GeckoLib block render-state data map", e);
        }
    }

    private static Field find(Class<?> state) {
        try {
            Field field = state.getDeclaredField("geckolib$data");
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException e) {
            throw new RuntimeException("GeckoLib field 'geckolib$data' not found in " + state.getSimpleName() + ". Is GeckoLib loaded?", e);
        }
    }

    private static final class OfEntity {
        private static final Field FIELD = find(EntityRenderState.class);
    }

    private static final class OfBlockEntity {
        private static final Field FIELD = find(BlockEntityRenderState.class);
    }
}
