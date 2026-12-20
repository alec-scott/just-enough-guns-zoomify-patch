package ttv.migami.jeg.mixin.cabin;

import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(RenderType.class)
public interface CabinGlassRenderTypeInvoker {
    @Invoker("create")
    static RenderType jeg$create(String name, RenderSetup setup) {
        throw new AssertionError();
    }
}
