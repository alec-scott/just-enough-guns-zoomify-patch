package ttv.migami.jeg.event;

import java.util.List;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.crafting.Recipe;
import ttv.migami.jeg.Reference;

public final class RecipeUnlockHandler {
    private RecipeUnlockHandler() {}

    public static final List<ResourceKey<Recipe<?>>> BULLETPROOF_RECIPES = List.of(
            key("bulletproof_vest_i"),
            key("bulletproof_vest_ii"),
            key("bulletproof_vest_iii"),
            key("bulletproof_vest_iv"),
            key("bulletproof_vest_v"),
            key("bulletproof_vest_vi"),
            key("bulletproof_helmet_i"),
            key("bulletproof_helmet_ii"),
            key("bulletproof_helmet_iii"),
            key("bulletproof_helmet_iv"),
            key("bulletproof_helmet_v"),
            key("bulletproof_helmet_vi"));

    private static ResourceKey<Recipe<?>> key(String path) {
        Identifier id = Reference.id(path);
        return ResourceKey.create(Registries.RECIPE, id);
    }
}
