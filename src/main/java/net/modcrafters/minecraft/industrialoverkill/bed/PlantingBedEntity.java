package net.modcrafters.minecraft.industrialoverkill.bed;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.datamaps.RegisterDataMapTypesEvent;
import net.modcrafters.minecraft.industrialoverkill.agri.AgriDockBlock;
import net.modcrafters.minecraft.industrialoverkill.upgrade.AutomationGroupMigration;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import zone.moddev.mc.lib.api.capabilities.ItemInventories.Address;
import zone.moddev.mc.lib.gui.runtime.component.MenuComponent;
import zone.moddev.mc.lib.gui.runtime.component.MenuComponentKey;
import zone.moddev.mc.lib.gui.runtime.component.MenuComponentRegistry;
import zone.moddev.mc.lib.machine.definition.MachineDefinition;
import zone.moddev.mc.lib.machine.neoforge.DefinedMachineEntity;
import zone.moddev.mc.lib.machine.neoforge.MachineContent;
import zone.moddev.mc.lib.machine.recipe.MachineRecipeType;

public final class PlantingBedEntity extends DefinedMachineEntity {
    static final int SEED_SLOT = 0;
    static final int SOIL_SLOT = 1;
    static final int FERTILIZER_SLOT = 2;
    public final PlantingBedProcessor grower;

    public static void register(IEventBus bus) {
        bus.addListener((RegisterDataMapTypesEvent event) -> event.register(BedCrop.CROPS));
        MachineContent.registerEntityFactory(FarmSupplies.id("not_a_hydroponic_bed"), PlantingBedEntity::new);
        var key = new MenuComponentKey<>(FarmSupplies.id("bed_planter"), MenuComponent.class);
        MenuComponentRegistry.GLOBAL.register(key, 0, context -> {
            if (context.client() || !(context.host() instanceof PlantingBedEntity bed)) return null;
            return new MenuComponent() {
                private Item previous;

                @Override
                public void beforeInteraction() { previous = bed.installedSeed(); }

                @Override
                public void afterInteraction() {
                    var seed = bed.installedSeed();
                    if (seed != previous && BedCrop.forSeed(seed) != null) {
                        bed.refreshPlanting();
                        bed.grower.plantedBy(context.inventory().player.getStringUUID());
                    }
                }
            };
        });
    }

    private PlantingBedEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, MachineDefinition definition,
        MachineRecipeType recipes) {
        super(type, pos, state, definition, recipes);
        grower = screenFeatures().findProcessor("grower", PlantingBedProcessor.class).orElseThrow();
        items.migrateLayout("seed", List.of(new Address("input", SEED_SLOT)));
        items.migrateLayout("soil", List.of(new Address("input", SOIL_SLOT)));
        items.migrateLayout("fertilizer", List.of(new Address("input", FERTILIZER_SLOT)));
        items.inventory("input").changes().subscribe(this::refreshPlanting);
    }

    @Override
    protected CompoundTag migrateMachineData(CompoundTag data, HolderLookup.Provider registries) {
        return AutomationGroupMigration.mergeInputs(super.migrateMachineData(data, registries),
            "input", "fertilizer", "seed", "soil");
    }

    private Item installedSeed() { return items.inventory("input").getStackInSlot(SEED_SLOT).getItem(); }

    public boolean hasCropSpace() {
        return level != null && AgriDockBlock.isCropSpace(level.getBlockState(worldPosition.above()));
    }

    @Override
    protected boolean processingAllowed() { return hasCropSpace(); }

    private void refreshPlanting() {
        if (level != null && !level.isClientSide)
            grower.readPlanting(installedSeed(), items.inventory("input").getStackInSlot(SOIL_SLOT).getItem());
    }

    @Override
    protected void beforeMachineTick() {
        // Reconcile restored inventories, including when redstone holds the processor.
        refreshPlanting();
    }
}
