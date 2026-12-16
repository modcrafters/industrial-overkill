package net.modcrafters.minecraft.industrialoverkill.bed;

import zone.moddev.mc.lib.machine.neoforge.MachineDataMaps;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryCodecs;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import net.neoforged.neoforge.registries.datamaps.DataMapType;

record BedCrop(Block plant, Item harvest, HolderSet<Block> soils, String ageProperty, float modelLiftPixels) {
    private static final Codec<BedCrop> CODEC = RecordCodecBuilder.<BedCrop>create(i -> i.group(
        BuiltInRegistries.BLOCK.byNameCodec().fieldOf("plant").forGetter(BedCrop::plant),
        BuiltInRegistries.ITEM.byNameCodec().fieldOf("harvest").forGetter(BedCrop::harvest),
        RegistryCodecs.homogeneousList(Registries.BLOCK).fieldOf("soils").forGetter(BedCrop::soils),
        Codec.STRING.optionalFieldOf("age_property", "").forGetter(BedCrop::ageProperty),
        Codec.FLOAT.optionalFieldOf("model_lift_pixels", 0f).forGetter(BedCrop::modelLiftPixels)
    ).apply(i, BedCrop::new)).validate(crop -> {
        if (crop.ageProperty.isEmpty() || crop.plant.getStateDefinition().getProperty(crop.ageProperty)
            instanceof IntegerProperty property && property.getPossibleValues().contains(0)) return DataResult.success(crop);
        return DataResult.error(() -> crop.plant + " needs a zero-based integer property named " + crop.ageProperty);
    });
    static final MachineDataMaps MAPS = new MachineDataMaps();
    static final DataMapType<Item, BedCrop> CROPS = MAPS.define(
        FarmSupplies.id("planting_bed_crops"), Registries.ITEM, CODEC, MachineDataMaps.Sync.REQUIRED);

    static BedCrop forSeed(Item item) {
        return item.builtInRegistryHolder().getData(CROPS);
    }

    static boolean acceptsSoil(Block soil) {
        return BuiltInRegistries.ITEM.getDataMap(CROPS).values().stream().anyMatch(crop -> crop.growsOn(soil));
    }

    boolean growsOn(Block soil) {
        return soil != Blocks.AIR && soils.contains(soil.builtInRegistryHolder());
    }

    private IntegerProperty age() {
        return (IntegerProperty) plant.getStateDefinition().getProperty(ageProperty);
    }

    int maxAge() {
        return ageProperty.isEmpty() ? 7 : age().getPossibleValues().size() - 1;
    }

    PlantingBedProcessor.PlantDisplay display(int stage) {
        var state = plant.defaultBlockState();
        int age = Math.min(stage, maxAge());
        if (ageProperty.isEmpty())
            return new PlantingBedProcessor.PlantDisplay(state, (age + 1) / 8f, modelLiftPixels);
        return new PlantingBedProcessor.PlantDisplay(state.setValue(age(), age), 1f, modelLiftPixels);
    }
}
