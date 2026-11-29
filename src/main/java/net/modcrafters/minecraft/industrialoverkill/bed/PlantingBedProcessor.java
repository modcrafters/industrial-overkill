package net.modcrafters.minecraft.industrialoverkill.bed;

import java.util.function.UnaryOperator;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import zone.moddev.mc.lib.machine.feature.MachinePlacement;
import zone.moddev.mc.lib.machine.feature.ProcessorMachine;
import zone.moddev.mc.lib.machine.feature.ProcessorState;
import zone.moddev.mc.lib.machine.feature.StorageAdmission;
import zone.moddev.mc.lib.machine.feature.StoredProcessor;

public final class PlantingBedProcessor extends StoredProcessor implements StorageAdmission {
    // Tenths of a work tick keep the planter bonus exact across pauses and reloads.
    private static final int RIPE = 48_000;
    private static final int WATER_PER_CROP = 250;
    private static final int FE_PER_TICK = 5;
    private final ProcessorState.Key<Item> seed = variables.value("seed", BuiltInRegistries.ITEM.byNameCodec(),
        Items.AIR, UnaryOperator.identity()).synced().define();
    private final ProcessorState.Key<Block> soil = variables.value("soil", BuiltInRegistries.BLOCK.byNameCodec(),
        Blocks.DIRT, UnaryOperator.identity()).synced().define();
    private final ProcessorState.Key<Integer> age = variables.integer("age", 0, Integer.MAX_VALUE, 0).synced().define();
    private final ProcessorState.Key<Integer> growth = variables.integer("growth", 0, RIPE, 0).define();
    private final ProcessorState.Key<Boolean> fertilized = variables.bool("fertilized", false).define();
    private final ProcessorState.Key<String> owner = variables.string("owner", "").define();
    private final ProcessorState.Key<String> planter = variables.string("planter", "").define();

    @Override
    protected void onPlaced(MachinePlacement placement) {
        if (placement.placer() != null) variables.set(owner, placement.placer().getStringUUID());
    }

    @Override
    public boolean acceptsItem(ProcessorMachine host, String member, ItemStack stack) {
        return switch (member) {
            case "seed/0" -> BedCrop.forSeed(stack.getItem()) != null;
            case "soil/0" -> BedCrop.acceptsSoil(soilBlock(stack.getItem()));
            default -> false;
        };
    }

    private static Block soilBlock(Item item) {
        if (item instanceof BlockItem blockItem) return blockItem.getBlock();
        if (item instanceof BucketItem bucket && bucket.content != Fluids.EMPTY && bucket.content.getBucket() == item)
            return bucket.content.defaultFluidState().createLegacyBlock().getBlock();
        return Blocks.AIR;
    }

    void readPlanting(Item seedItem, Item soilItem) {
        var substrate = soilItem == Items.AIR ? Blocks.DIRT : soilBlock(soilItem);
        if (seedItem == variables.get(seed) && substrate == variables.get(soil)) return;
        variables.update(() -> {
            if (variables.get(seed) != seedItem) {
                variables.set(seed, seedItem);
                variables.set(growth, 0);
                variables.set(age, 0);
                variables.set(fertilized, false);
                variables.set(planter, "");
            }
            variables.set(soil, substrate);
        });
    }

    void plantedBy(String uuid) { variables.update(() -> variables.set(planter, uuid)); }

    private BedCrop plantedCrop() {
        var crop = BedCrop.forSeed(variables.get(seed));
        return crop != null && crop.growsOn(variables.get(soil)) ? crop : null;
    }

    public record PlantDisplay(BlockState state, float heightScale, float modelLiftPixels) {}

    public PlantDisplay visiblePlant() {
        var crop = plantedCrop();
        return crop == null ? null : crop.display(variables.get(age));
    }

    public Item displayedHarvest() {
        var crop = BedCrop.forSeed(variables.get(seed));
        return crop == null ? Items.AIR : crop.harvest();
    }

    public BlockState visibleSoil() {
        var state = variables.get(soil).defaultBlockState();
        return state.is(Blocks.FARMLAND) ? state.setValue(FarmBlock.MOISTURE, 7) : state;
    }

    public static int progress(BlockEntity host) {
        return host instanceof PlantingBedEntity bed ? bed.grower.variables.get(bed.grower.growth) : 0;
    }

    public static int progressMax(BlockEntity host) { return RIPE; }

    @Override
    public boolean canStart(ProcessorState state, ProcessorMachine host) { return plantedCrop() != null; }

    @Override
    public ProcessState process(ProcessorState state, ProcessorMachine host, int deltaTicks) {
        var crop = plantedCrop();
        if (crop == null) return ProcessState.IDLE;
        var resources = host.resources();
        int current = state.get(growth);
        if (current < RIPE) {
            boolean fed = state.get(fertilized);
            boolean ownerPlanted = !state.get(planter).isEmpty() && state.get(planter).equals(state.get(owner));
            try (var tx = resources.begin()) {
                if (current == 0) {
                    if (resources.fluids("water").extract(0, WATER_PER_CROP, tx) != WATER_PER_CROP)
                        return ProcessState.STALLED;
                    fed = resources.items("input").extract(PlantingBedEntity.FERTILIZER_SLOT, 1, tx) == 1;
                }
                int rate = (ownerPlanted ? 11 : 10) * (fed ? 2 : 1);
                int ticks = Math.min(deltaTicks, Math.ceilDiv(RIPE - current, rate));
                long energy = (long) FE_PER_TICK * ticks;
                if (resources.energy("energy").consume(energy, tx) != energy) return ProcessState.STALLED;
                current = Math.min(RIPE, current + ticks * rate);
                tx.commit();
            }
            state.set(growth, current);
            state.set(fertilized, fed);
            int maxAge = crop.maxAge();
            state.set(age, (int) Math.min(maxAge, current * (maxAge + 1L) / RIPE));
            if (current < RIPE) return ProcessState.RUNNING;
        }
        try (var tx = resources.begin()) {
            if (resources.items("output").insert(new ItemStack(crop.harvest()), tx) != 1) return ProcessState.BLOCKED;
            tx.commit();
        }
        state.set(growth, 0);
        state.set(age, 0);
        state.set(fertilized, false);
        return ProcessState.RUNNING;
    }
}
