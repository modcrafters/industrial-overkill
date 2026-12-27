package net.modcrafters.minecraft.industrialoverkill.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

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
import zone.moddev.mc.lib.gui.client.recipe.MachineRecipeView;
import zone.moddev.mc.lib.gui.client.recipe.ProjectedRecipeCatalog;
import zone.moddev.mc.lib.gui.client.recipe.RecipeCatalog.Choice;
import zone.moddev.mc.lib.gui.client.recipe.RecipeCatalog.Group;
import zone.moddev.mc.lib.gui.client.recipe.RecipeDrawer;
import zone.moddev.mc.lib.gui.client.recipe.RecipeGrid;
import zone.moddev.mc.lib.machine.neoforge.MachineContent;

@EventBusSubscriber(modid = IndustrialOverkill.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class FarmRecipeCatalog {
    public record Entry(ResourceLocation id, MachineRecipeView view) {}

    private static final Map<ResourceLocation, ProjectedRecipeCatalog<Entry>> CATALOGS =
        FarmRecipeBooks.MACHINES.stream().collect(Collectors.toUnmodifiableMap(id -> id, FarmRecipeCatalog::project));

    private FarmRecipeCatalog() {}

    public static List<Entry> makerEntries() {
        return CATALOGS.get(FarmRecipeBooks.FERTILIZER_MAKER).entries();
    }

    private static ProjectedRecipeCatalog<Entry> project(ResourceLocation machine) {
        boolean maker = machine.equals(FarmRecipeBooks.FERTILIZER_MAKER);
        return new ProjectedRecipeCatalog<>(level -> entries(machine, level),
            maker ? (a, b) -> 0 : Comparator.comparing(Entry::id), entries -> {
                var choices = entries.stream().map(entry -> new Choice(entry.id().toString(), entry.view())).toList();
                var title = Component.translatable("block." + machine.getNamespace() + "." + machine.getPath());
                return List.of(new Group(machine.toString(), title, new ItemStack(MachineContent.item(machine)), choices));
            }, (group, choice) -> false);
    }

    private static List<Entry> entries(ResourceLocation machine, ClientLevel level) {
        var grid = RecipeGrid.find(machine).orElse(RecipeGrid.DEFAULT);
        var entries = new ArrayList<Entry>();
        if (machine.equals(FarmRecipeBooks.FERTILIZER_MAKER)) {
            FertilizerMakerProcessor.recipePreviews().forEach(entry ->
                entries.add(new Entry(entry.id(), new MachineRecipeView(entry.recipe(), grid))));
        } else {
            MachineContent.recipeType(machine).recipes(level.getRecipeManager())
                .forEach(entry -> entries.add(new Entry(entry.id(), new MachineRecipeView(entry.value().recipe(), grid))));
        }
        entries.removeIf(entry -> !entry.view().available());
        return entries;
    }

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            DrawerFactories.GLOBAL.register(FarmRecipeBooks.DRAWER, (screen, definition) ->
                new RecipeDrawer(screen, definition, CATALOGS.get(screen.getMenu().bound.screen().id())));
        });
    }

}
