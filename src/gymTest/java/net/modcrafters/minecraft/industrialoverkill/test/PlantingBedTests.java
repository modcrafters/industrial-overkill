package net.modcrafters.minecraft.industrialoverkill.test;

import static net.modcrafters.minecraft.industrialoverkill.test.AnimalGymTests.require;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.DirectionalPlaceContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.modcrafters.minecraft.industrialoverkill.bed.PlantingBedEntity;
import net.modcrafters.minecraft.industrialoverkill.bed.PlantingBedProcessor;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.api.capabilities.ItemStorage;
import zone.moddev.mc.lib.api.capabilities.RelativeFace;
import zone.moddev.mc.lib.gui.model.elements.SlotElement;
import zone.moddev.mc.lib.gui.runtime.MachineMenu;
import zone.moddev.mc.lib.machine.definition.MachineColors;
import zone.moddev.mc.lib.machine.feature.MachinePlacement;
import zone.moddev.mc.lib.machine.neoforge.MachineVisualState;
import zone.moddev.mc.lib.machine.presentation.VisualCondition;

@GameTestHolder("industrial_overkill_agri")
@PrefixGameTestTemplate(false)
public final class PlantingBedTests {
    @GameTest(template = "gym_empty")
    public static void bedRestoresThreeFilteredSlotsIntoOneInput(GameTestHelper h) {
        var bed = place(h);
        var registries = h.getLevel().registryAccess();
        var saved = bed.saveWithoutMetadata(registries);
        var inventories = saved.getCompound("items").getCompound("Inventories");
        inventories.remove("input");
        var groups = saved.getCompound("automation").getCompound("groups");
        var template = groups.getCompound("input");
        groups.remove("input");
        var names = List.of("seed", "soil", "fertilizer");
        var stacks = List.of(new ItemStack(Items.CACTUS), new ItemStack(Items.SAND), new ItemStack(Items.BONE_MEAL, 12));
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            var old = new ItemStorage(1);
            old.slotId(0, name + "/0").setStackInSlot(0, stacks.get(i));
            inventories.put(name, old.serializeNBT(registries));
            var group = template.copy();
            group.getCompound("sides").putString("front", name.equals("soil") ? "both" : "disabled");
            groups.put(name, group);
        }
        bed.loadWithComponents(saved, registries);
        var inputs = bed.items.inventory("input");
        var group = bed.screenAutomation().groups().stream().filter(g -> g.id().equals("input")).findFirst().orElseThrow();
        var water = bed.screenAutomation().groups().stream().filter(g -> g.id().equals("water")).findFirst().orElseThrow();
        require(group.colour() == MachineColors.parse("input.secondary") && water.colour() == MachineColors.parse("fluid.primary"),
            "The bed shows a purple item input and blue irrigation water");
        require(group.members().equals(List.of(0, 1, 2)) && group.sides().get(RelativeFace.FRONT) == IoMode.INPUT
            && bed.screenAutomation().groups().stream().noneMatch(g -> names.contains(g.id())),
            "One input group receives items on the old insertion faces");
        for (int slot = 0; slot < stacks.size(); slot++) {
            require(ItemStack.matches(inputs.getStackInSlot(slot), stacks.get(slot)), "Restore the old stack in slot " + slot);
            for (int item = 0; item < stacks.size(); item++)
                require(inputs.isItemValid(slot, stacks.get(item)) == (item == slot), "Each input keeps its own filter");
        }
        require(inputs.getSlotLimit(0) == 1 && inputs.getSlotLimit(1) == 1 && inputs.getSlotLimit(2) == 64,
            "Seed and soil take one item each and fertilizer stacks");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void bedReservesHeadroomAndWaitsForObstructionsToClear(GameTestHelper h) {
        var level = h.getLevel();
        var base = h.absolutePos(new BlockPos(2, 2, 2));
        var above = base.above();
        var block = BuiltInRegistries.BLOCK.get(FarmSupplies.id("not_a_hydroponic_bed"));
        var context = new DirectionalPlaceContext(level, base, Direction.DOWN, new ItemStack(block), Direction.UP);
        level.setBlockAndUpdate(above, Blocks.STONE.defaultBlockState());
        require(block.getStateForPlacement(context) == null, "Placement needs one clear block above the tray");

        // A bed from an older save can already have a ceiling.
        var bed = place(h);
        bed.items.inventory("input").insertItem(0, new ItemStack(Items.WHEAT_SEEDS), false);
        bed.energy.setStored(100);
        bed.fluids.restoreFluid(0, new FluidStack(Fluids.WATER, 250));
        bed.serverTick();
        require(level.getBlockState(above).is(Blocks.STONE) && !bed.hasCropSpace() && !bed.extensionsReady()
            && bed.energy.stored() == 100
            && bed.fluids.getFluidInTank(0).getAmount() == 250, "A covered bed preserves the ceiling and its inputs");
        level.removeBlock(above, false);
        level.getBlockState(base).tick(level, base, level.random);
        var space = level.getBlockState(above);
        require(bed.hasCropSpace() && bed.extensionsReady() && !space.canBeReplaced()
            && space.getCollisionShape(level, above).isEmpty(),
            "The bed reserves a passable cell for the crop");
        bed.serverTick();
        require(PlantingBedProcessor.progress(bed) == 10, "Growth begins when headroom is available");
        level.removeBlock(base, false);
        require(level.isEmptyBlock(above), "Breaking the bed releases the reserved cell");
        var placed = block.getStateForPlacement(context);
        require(placed != null, "An empty cell allows placement");
        level.setBlockAndUpdate(base, placed);
        require(level.getBlockState(above).equals(space), "A newly placed bed reserves the cell immediately");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void bedRendersItsSoilAndHoldsOneRipeHarvest(GameTestHelper h) {
        var bed = place(h);
        var input = bed.items.inventory("input");
        require(!input.insertItem(1, new ItemStack(Items.COBBLESTONE), false).isEmpty(), "Reject unsuitable soils");
        input.insertItem(0, new ItemStack(Items.NETHER_WART), false);
        input.insertItem(2, new ItemStack(Items.BONE_MEAL), false);
        bed.fluids.restoreFluid(0, new FluidStack(Fluids.WATER, 250));
        bed.energy.setStored(100);
        bed.serverTick();
        require(bed.grower.visibleSoil().is(Blocks.DIRT) && bed.grower.visiblePlant() == null
            && bed.energy.stored() == 100, "Wart cannot grow in the built-in dirt");
        require(bed.grower.displayedHarvest() == Items.NETHER_WART, "The display identifies a seed even in unsuitable soil");
        requireLights(bed, false);
        input.insertItem(1, new ItemStack(Items.SOUL_SAND), false);
        bed.energy.setStored(4);
        bed.serverTick();
        require(bed.fluids.getFluidInTank(0).getAmount() == 250 && input.getStackInSlot(2).getCount() == 1
            && bed.energy.stored() == 4, "An unpowered start leaves all supplies intact");
        var output = bed.items.inventory("output");
        for (int slot = 0; slot < output.getSlots(); slot++) output.setStackInSlot(slot, new ItemStack(Items.STONE, 64));
        bed.energy.setStored(12_005);
        bed.serverTick();
        requireLights(bed, true);
        for (int tick = 1; tick < 2400; tick++) bed.serverTick();
        requireLights(bed, false);
        var registries = h.getLevel().registryAccess();
        bed.loadWithComponents(bed.saveWithoutMetadata(registries), registries);
        var replica = (PlantingBedEntity) bed.getType().create(bed.getBlockPos(), bed.getBlockState());
        replica.loadWithComponents(bed.getUpdateTag(registries), registries);
        require(replica.grower.visibleSoil().is(Blocks.SOUL_SAND)
            && replica.grower.visiblePlant().state().getValue(NetherWartBlock.AGE) == 3, "Tracking clients see ripe wart on soul sand");
        bed.serverTick();
        require(bed.energy.stored() == 5 && input.getStackInSlot(2).isEmpty() && bed.fluids.getFluidInTank(0).isEmpty(),
            "A blocked ripe crop waits without charging again");
        output.setStackInSlot(0, ItemStack.EMPTY);
        bed.serverTick();
        bed.serverTick();
        require(output.getStackInSlot(0).is(Items.NETHER_WART) && output.getStackInSlot(0).getCount() == 1
            && input.getStackInSlot(0).is(Items.NETHER_WART) && bed.energy.stored() == 5,
            "Deliver once after reload, retain the planted seed, and wait for the next water dose");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void bedGrowsSugarCaneAndCactusOnSand(GameTestHelper h) {
        var bed = place(h);
        var input = bed.items.inventory("input");
        var output = bed.items.inventory("output");
        for (var plant : List.of(Blocks.SUGAR_CANE, Blocks.CACTUS)) {
            var item = plant.asItem();
            require(input.insertItem(0, new ItemStack(item), false).isEmpty(), "The plant itself fits the seed slot");
            require(bed.grower.visiblePlant() == null, "Sandy crops wait for a suitable soil");
            for (var sand : List.of(Items.SAND, Items.RED_SAND)) {
                require(input.insertItem(1, new ItemStack(sand), false).isEmpty(), "Both types of sand fit the soil slot");
                var seedling = bed.grower.visiblePlant();
                require(seedling != null && seedling.state().is(plant) && seedling.heightScale() < 1f
                    && bed.grower.displayedHarvest() == item, "Each sand supports the crop and its harvest icon");
                input.extractItem(1, 1, false);
            }
            input.insertItem(1, new ItemStack(Items.SAND), false);
            bed.fluids.restoreFluid(0, new FluidStack(Fluids.WATER, 250));
            input.insertItem(2, new ItemStack(Items.BONE_MEAL), false);
            bed.energy.setStored(12_000);
            for (int tick = 0; tick < 2399; tick++) bed.serverTick();
            require(bed.grower.visiblePlant().heightScale() == 1f, "A mature plant reaches its full model height");
            bed.serverTick();
            require(output.extractItem(0, 1, false).is(item) && input.getStackInSlot(0).is(item),
                "The bed harvests the sandy crop and keeps the planting item");
            input.extractItem(0, 1, false);
            input.extractItem(1, 1, false);
        }
        input.insertItem(0, new ItemStack(Items.WHEAT_SEEDS), false);
        input.insertItem(1, new ItemStack(Items.SAND), false);
        require(bed.grower.visiblePlant() == null, "Ordinary crops still require their own soils");
        h.succeed();
    }

    @GameTest(template = "gym_empty")
    public static void bedRemembersWhoLoadedItsCurrentSeed(GameTestHelper h) {
        var bed = place(h);
        var owner = h.makeMockServerPlayerInLevel();
        bed.grower.placed(new MachinePlacement(h.getLevel(), bed.getBlockPos(), bed.getBlockState(), owner, ItemStack.EMPTY));
        bed.energy.setStored(100);
        bed.fluids.restoreFluid(0, new FluidStack(Fluids.WATER, 1000));
        var menu = new MachineMenu(1, owner.getInventory(), bed);
        owner.containerMenu = menu;
        try {
            var slot = (SlotElement) menu.bound.screen().find("bed_seed").orElseThrow();
            menu.setCarried(new ItemStack(Items.WHEAT_SEEDS));
            menu.clicked(menu.slot(slot).index, 0, ClickType.PICKUP, owner);
            bed.serverTick();
            require(PlantingBedProcessor.progress(bed) == 11, "The owner's planted seed gets 10% extra growth");
            require(bed.grower.displayedHarvest() == Items.WHEAT, "Wheat seeds display wheat");
            var registries = h.getLevel().registryAccess();
            bed.loadWithComponents(bed.saveWithoutMetadata(registries), registries);
            bed.serverTick();
            require(PlantingBedProcessor.progress(bed) == 22, "The same planter and progress survive reload");
            var input = bed.items.inventory("input");
            var oldSeed = input.extractItem(0, 1, false);
            require(bed.grower.displayedHarvest() == Items.AIR, "Removing the seed clears the output icon");
            input.insertItem(0, oldSeed, false);
            bed.serverTick();
            require(PlantingBedProcessor.progress(bed) == 10, "Automated replanting starts fresh even with the same seed");
        } finally {
            menu.removed(owner);
        }
        h.succeed();
    }

    private static void requireLights(PlantingBedEntity bed, boolean expected) {
        var replica = (PlantingBedEntity) bed.getType().create(bed.getBlockPos(), bed.getBlockState());
        var registries = bed.getLevel().registryAccess();
        replica.loadWithComponents(bed.getUpdateTag(registries), registries);
        var variables = replica.getModelData().get(MachineVisualState.VARIABLES);
        var casing = bed.definition.modelParts().stream().filter(part -> part.id().equals("working_lights")).findFirst().orElseThrow();
        var screen = bed.definition.modelParts().stream().filter(part -> part.overlay() != null
            && FarmSupplies.id("block/agricultural/not_a_hydroponic_bed/front_powered").equals(part.overlay().texture()))
            .findFirst().orElseThrow();
        require(screen.overlay().emissive() && VisualCondition.compile(screen.when(), variables).test(variables) == expected
            && VisualCondition.compile(casing.when(), variables).test(variables) == expected
            && replica.grower.processing() == expected, "Display, harvest icon, soil strip and casing lights follow work on tracking clients");
    }

    private static PlantingBedEntity place(GameTestHelper h) {
        var pos = h.absolutePos(new BlockPos(2, 2, 2));
        h.getLevel().setBlockAndUpdate(pos, BuiltInRegistries.BLOCK.get(FarmSupplies.id("not_a_hydroponic_bed")).defaultBlockState());
        return (PlantingBedEntity) h.getLevel().getBlockEntity(pos);
    }
}
