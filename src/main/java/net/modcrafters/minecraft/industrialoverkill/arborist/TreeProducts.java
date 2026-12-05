package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.Map;
import java.util.List;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Comparator;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryCodecs;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.BlockItem;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.neoforged.neoforge.registries.datamaps.DataMapType;
import net.neoforged.neoforge.registries.datamaps.RegisterDataMapTypesEvent;
import net.neoforged.neoforge.registries.datamaps.DataMapsUpdatedEvent;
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

    record Timber(HolderSet<Block> logs, HolderSet<Block> leaves, boolean wideTrunk, boolean needsLeaves) {
        static final Codec<Timber> CODEC = RecordCodecBuilder.create(i -> i.group(
            RegistryCodecs.homogeneousList(Registries.BLOCK).fieldOf("logs").forGetter(Timber::logs),
            RegistryCodecs.homogeneousList(Registries.BLOCK).fieldOf("leaves").forGetter(Timber::leaves),
            Codec.BOOL.optionalFieldOf("wide_trunk", false).forGetter(Timber::wideTrunk),
            Codec.BOOL.optionalFieldOf("requires_leaves", false).forGetter(Timber::needsLeaves)).apply(i, Timber::new));
    }

    private static final DataMapType<Block, Timber> TREES = DataMapType.builder(
        FarmSupplies.id("arborist_trees"), Registries.BLOCK, Timber.CODEC).synced(Timber.CODEC, false).build();
    private record Index(Map<Block, List<OrchardTree>> logs, Map<ResourceLocation, OrchardTree> saplings) {}
    private static volatile Index trees = new Index(Map.of(), Map.of());

    public static void reload(DataMapsUpdatedEvent event) {
        event.ifRegistry(Registries.BLOCK, registry -> {
            var byLog = new HashMap<Block, List<OrchardTree>>();
            var bySapling = new HashMap<ResourceLocation, OrchardTree>();
            registry.getDataMap(TREES).forEach((key, timber) -> {
                var tree = new OrchardTree(key.location(), registry.get(key), timber);
                bySapling.put(key.location(), tree);
                for (var log : timber.logs()) byLog.computeIfAbsent(log.value(), unused -> new ArrayList<>()).add(tree);
            });
            byLog.replaceAll((log, kinds) -> kinds.stream().sorted(Comparator.comparing(OrchardTree::id)).toList());
            trees = new Index(Map.copyOf(byLog), Map.copyOf(bySapling));
        });
    }

    static List<OrchardTree> forLog(BlockState state) { return trees.logs.getOrDefault(state.getBlock(), List.of()); }
    static OrchardTree forSapling(ResourceLocation id) { return trees.saplings.get(id); }

    static OrchardTree forDecayingLeaf(BlockState state) {
        if (state.getOptionalValue(LeavesBlock.DISTANCE).orElse(0) != LeavesBlock.DECAY_DISTANCE
            || state.getOptionalValue(LeavesBlock.PERSISTENT).orElse(true)) return null;
        return trees.saplings.values().stream().filter(tree -> tree.canopy(state))
            .min(Comparator.comparing(OrchardTree::id)).orElse(null);
    }

    static boolean isSapling(ItemStack stack) {
        return stack.is(ItemTags.SAPLINGS) || stack.getItem() instanceof BlockItem plant
            && plant.getBlock().builtInRegistryHolder().getData(TREES) != null;
    }

    public static void register(RegisterDataMapTypesEvent event) {
        event.register(FRUIT);
        event.register(SAP);
        event.register(TREES);
    }
}
