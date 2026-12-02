package ttv.migami.jeg.mixin;

import net.minecraft.client.gui.components.EditBox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The selection anchor, which EditBox has a setter for but no getter (the radio screen draws its own text). */
@Mixin(EditBox.class)
public interface EditBoxAccessor {
    @Accessor("highlightPos")
    int jeg$getHighlightPos();
}
