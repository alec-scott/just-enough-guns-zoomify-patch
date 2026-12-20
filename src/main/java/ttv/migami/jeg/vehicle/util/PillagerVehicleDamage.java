package ttv.migami.jeg.vehicle.util;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.illager.Pillager;
import org.jetbrains.annotations.Nullable;

public final class PillagerVehicleDamage {
    public static final float SCALE = 0.5F;

    private PillagerVehicleDamage() {}

    public static float scale(@Nullable Entity operator) {
        return operator instanceof Pillager ? SCALE : 1.0F;
    }
}
