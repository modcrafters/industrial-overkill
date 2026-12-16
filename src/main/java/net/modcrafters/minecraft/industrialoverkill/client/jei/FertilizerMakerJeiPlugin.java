package net.modcrafters.minecraft.industrialoverkill.client.jei;

import zone.moddev.mc.lib.client.jei.GridRecipeCategory;
import java.util.List;

import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmRecipeBooks;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import net.modcrafters.minecraft.industrialoverkill.client.FarmRecipeCatalog;
import net.modcrafters.minecraft.industrialoverkill.client.FarmRecipeCatalog.Entry;
import zone.moddev.mc.lib.machine.neoforge.MachineContent;

/** Optional JEI integration for the maker's custom processor. */
@JeiPlugin
public final class FertilizerMakerJeiPlugin implements IModPlugin {

    private static final RecipeType<Entry> TYPE = RecipeType.create(
        FarmRecipeBooks.FERTILIZER_MAKER.getNamespace(), FarmRecipeBooks.FERTILIZER_MAKER.getPath(), Entry.class);
    private List<Entry> entries = List.of();

    @Override
    public ResourceLocation getPluginUid() {
        return FarmSupplies.id("fertilizer_maker_jei");
    }

    @Override
    public void registerCategories(IRecipeCategoryRegistration registration) {
        entries = FarmRecipeCatalog.makerEntries();
        registration.addRecipeCategories(new GridRecipeCategory<>(TYPE,
            Component.translatable("block.industrial_overkill.fertilizer_maker"),
            registration.getJeiHelpers().getGuiHelper().createDrawableItemStack(icon()), entries, Entry::view, Entry::id));
    }

    @Override
    public void registerRecipes(IRecipeRegistration registration) {
        registration.addRecipes(TYPE, entries);
    }

    @Override
    public void registerRecipeCatalysts(IRecipeCatalystRegistration registration) {
        registration.addRecipeCatalyst(icon(), TYPE);
    }

    private static ItemStack icon() {
        return new ItemStack(MachineContent.item(FarmRecipeBooks.FERTILIZER_MAKER));
    }

}
