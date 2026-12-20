package net.modcrafters.minecraft.industrialoverkill.client;

import zone.moddev.mc.lib.gui.client.recipe.RecipeGrid;
import zone.moddev.mc.lib.gui.client.recipe.MachineRecipeView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.modcrafters.minecraft.industrialoverkill.IndustrialOverkill;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmRecipeBooks;
import net.modcrafters.minecraft.industrialoverkill.waste.FertilizerMakerProcessor;
import zone.moddev.mc.lib.gui.client.DrawerFactories;
import zone.moddev.mc.lib.gui.client.recipe.ProjectedRecipeCatalog;
import zone.moddev.mc.lib.gui.client.recipe.RecipeCatalog;
import zone.moddev.mc.lib.gui.client.recipe.RecipeDrawer;
import zone.moddev.mc.lib.machine.neoforge.MachineContent;

@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class FarmRecipeCatalog implements RecipeCatalog {
    public record Entry(ResourceLocation id, MachineRecipeView view) {}

    private static final ProjectedRecipeCatalog<Entry> MAKER = project(FarmRecipeBooks.FERTILIZER_MAKER);
    private static final ProjectedRecipeCatalog<Entry> FILTER = project(FarmRecipeBooks.SEWAGE_FILTER);
    private final ProjectedRecipeCatalog<Entry> catalog;

    private FarmRecipeCatalog(ResourceLocation machine) {
        catalog = machine.equals(FarmRecipeBooks.SEWAGE_FILTER) ? FILTER : MAKER;
    }

    public static List<Entry> makerEntries() { return MAKER.entries(); }

    private static ProjectedRecipeCatalog<Entry> project(ResourceLocation machine) {
        boolean filter = machine.equals(FarmRecipeBooks.SEWAGE_FILTER);
        return new ProjectedRecipeCatalog<>(level -> entries(filter, level),
            filter ? Comparator.comparing(Entry::id) : (a, b) -> 0, entries -> {
                var choices = entries.stream().map(entry -> new Choice(entry.id().toString(), entry.view())).toList();
                var title = Component.translatable("block." + machine.getNamespace() + "." + machine.getPath());
                return List.of(new Group(machine.toString(), title, new ItemStack(MachineContent.item(machine)), choices));
            }, (group, choice) -> false);
    }

    private static List<Entry> entries(boolean filter, ClientLevel level) {
        var grid = RecipeGrid.find(filter ? FarmRecipeBooks.SEWAGE_FILTER : FarmRecipeBooks.FERTILIZER_MAKER)
            .orElse(RecipeGrid.DEFAULT);
        var entries = new ArrayList<Entry>();
        if (filter) {
            MachineContent.recipeType(FarmRecipeBooks.SEWAGE_FILTER).recipes(level.getRecipeManager())
                .forEach(entry -> entries.add(new Entry(entry.id(), new MachineRecipeView(entry.value().recipe(), grid))));
        } else {
            FertilizerMakerProcessor.recipePreviews().forEach(entry ->
                entries.add(new Entry(entry.id(), new MachineRecipeView(entry.recipe(), grid))));
        }
        entries.removeIf(entry -> !entry.view().available());
        return entries;
    }

    @Override public List<Group> groups() { return catalog.groups(); }
    @Override public boolean select(Group group, Choice choice) { return false; }

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            DrawerFactories.GLOBAL.register(FarmRecipeBooks.DRAWER, (screen, definition) ->
                new RecipeDrawer(screen, definition, new FarmRecipeCatalog(screen.getMenu().bound.screen().id())));
        });
    }

}
