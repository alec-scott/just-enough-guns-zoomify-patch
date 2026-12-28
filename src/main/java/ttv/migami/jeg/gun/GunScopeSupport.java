package ttv.migami.jeg.gun;

import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import ttv.migami.jeg.Reference;
import ttv.migami.jeg.item.attachment.AttachmentType;
import ttv.migami.jeg.item.attachment.GunAttachments;

public final class GunScopeSupport {
    private static final Identifier TELESCOPIC_SIGHT = Reference.id("telescopic_sight");

    private GunScopeSupport() {
    }

    public static boolean hasTelescopicSight(ItemStack stack) {
        return GunAttachments.id(stack, AttachmentType.SCOPE)
                .filter(TELESCOPIC_SIGHT::equals)
                .isPresent();
    }
}
