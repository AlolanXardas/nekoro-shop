package dev.xardas.nekoroshop.mixin;

import java.util.Map;

import com.google.gson.JsonElement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.item.crafting.RecipeManager;

import dev.xardas.nekoroshop.NekoroShop;
import dev.xardas.nekoroshop.ShopConfig;

/** The Shop Table and the Shop Catalog have no recipe while shop.json turns them off. */
@Mixin(RecipeManager.class)
public abstract class RecipeManagerMixin {
    @Inject(method = "apply(Ljava/util/Map;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V",
            at = @At("HEAD"))
    private void nekoroShop$switchRecipes(Map<ResourceLocation, JsonElement> recipes, ResourceManager manager, ProfilerFiller profiler, CallbackInfo ci) {
        ShopConfig.loadSettings();
        if (!ShopConfig.shopTable) recipes.remove(NekoroShop.id(NekoroShop.BLOCK_NAME));
        if (!ShopConfig.shopCatalog) recipes.remove(NekoroShop.id(NekoroShop.CATALOG_NAME));
    }
}
