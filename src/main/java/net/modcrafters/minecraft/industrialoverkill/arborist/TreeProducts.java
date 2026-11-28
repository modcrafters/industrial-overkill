package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.Map;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.neoforged.neoforge.registries.datamaps.DataMapType;
import net.neoforged.neoforge.registries.datamaps.RegisterDataMapTypesEvent;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import zone.moddev.mc.lib.machine.ingredient.FluidAmount;

public final class TreeProducts {
    private static final Codec<Map<String, String>> PROPERTIES = Codec.unboundedMap(Codec.STRING, Codec.STRING);
    public record Fruit(Map<String, String> ripe, Map<String, String> after, ItemStack drop) {
        static final Codec<Fruit> CODEC = RecordCodecBuilder.create(i -> i.group(
            PROPERTIES.fieldOf("ripe").forGetter(Fruit::ripe),
            PROPERTIES.fieldOf("after").forGetter(Fruit::after),
            ItemStack.CODEC.fieldOf("drop").forGetter(Fruit::drop)).apply(i, Fruit::new));

        public BlockState pick(BlockState state) {
            for (var entry : ripe.entrySet()) {
                if (apply(state, entry.getKey(), entry.getValue()) != state) return null;
            }
            var result = state;
            for (var entry : after.entrySet()) {
                result = apply(result, entry.getKey(), entry.getValue());
                if (result == null) return null;
            }
            return result == state ? null : result;
        }

        private static BlockState apply(BlockState state, String name, String value) {
            var property = state.getBlock().getStateDefinition().getProperty(name);
            return property == null ? null : set(state, property, value);
        }

        private static <T extends Comparable<T>> BlockState set(BlockState state, Property<T> property, String value) {
            return property.getValue(value).map(v -> state.setValue(property, v)).orElse(null);
        }
    }

    public record Sap(FluidAmount fluid, int cooldown) {
        static final Codec<Sap> CODEC = RecordCodecBuilder.create(i -> i.group(
            FluidAmount.CODEC.fieldOf("fluid").forGetter(Sap::fluid),
            Codec.intRange(1, Integer.MAX_VALUE).fieldOf("cooldown_ticks").forGetter(Sap::cooldown)).apply(i, Sap::new));
    }

    public static final DataMapType<Block, Fruit> FRUIT = DataMapType.builder(
        FarmSupplies.id("arborist_fruit"), Registries.BLOCK, Fruit.CODEC).build();
    public static final DataMapType<Block, Sap> SAP = DataMapType.builder(
        FarmSupplies.id("arborist_sap"), Registries.BLOCK, Sap.CODEC).build();

    public static void register(RegisterDataMapTypesEvent event) {
        event.register(FRUIT);
        event.register(SAP);
    }
}
