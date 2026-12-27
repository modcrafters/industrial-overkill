package net.modcrafters.minecraft.industrialoverkill.arborist;

import zone.moddev.mc.lib.machine.neoforge.MachineDataMaps;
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

    private static final MachineDataMaps MAPS = new MachineDataMaps();
    public static final DataMapType<Block, Fruit> FRUIT = MAPS.define(
        FarmSupplies.id("arborist_fruit"), Registries.BLOCK, Fruit.CODEC, MachineDataMaps.Sync.SERVER_ONLY);
    public static final DataMapType<Block, Sap> SAP = MAPS.define(
        FarmSupplies.id("arborist_sap"), Registries.BLOCK, Sap.CODEC, MachineDataMaps.Sync.SERVER_ONLY);
    public static final DataMapType<Block, Integer> TAP_TICKS_PER_MB = MAPS.define(
        FarmSupplies.id("tree_tap_ticks_per_mb"), Registries.BLOCK, Codec.intRange(1, Integer.MAX_VALUE),
        MachineDataMaps.Sync.OPTIONAL);
    public static final DataMapType<Block, Integer> SAP_CAPACITY = MAPS.define(
        FarmSupplies.id("tree_sap_capacity"), Registries.BLOCK, Codec.intRange(1, Integer.MAX_VALUE),
        MachineDataMaps.Sync.OPTIONAL);

    record Timber(HolderSet<Block> logs, HolderSet<Block> leaves, boolean wideTrunk, boolean needsLeaves) {
        static final Codec<Timber> CODEC = RecordCodecBuilder.create(i -> i.group(
            RegistryCodecs.homogeneousList(Registries.BLOCK).fieldOf("logs").forGetter(Timber::logs),
            RegistryCodecs.homogeneousList(Registries.BLOCK).fieldOf("leaves").forGetter(Timber::leaves),
            Codec.BOOL.optionalFieldOf("wide_trunk", false).forGetter(Timber::wideTrunk),
            Codec.BOOL.optionalFieldOf("requires_leaves", false).forGetter(Timber::needsLeaves)).apply(i, Timber::new));
    }

    private static final DataMapType<Block, Timber> TREES = MAPS.define(
        FarmSupplies.id("arborist_trees"), Registries.BLOCK, Timber.CODEC, MachineDataMaps.Sync.OPTIONAL);
    private record Index(Map<Block, List<OrchardTree>> logs, Map<ResourceLocation, OrchardTree> saplings) {}
    private static final MachineDataMaps.Index<Block, Index> TREES_INDEX = new MachineDataMaps.Index<>(
        Registries.BLOCK, new Index(Map.of(), Map.of()), registry -> {
            var byLog = new HashMap<Block, List<OrchardTree>>();
            var bySapling = new HashMap<ResourceLocation, OrchardTree>();
            registry.getDataMap(TREES).forEach((key, timber) -> {
                var tree = new OrchardTree(key.location(), registry.get(key), timber);
                bySapling.put(key.location(), tree);
                for (var log : timber.logs()) byLog.computeIfAbsent(log.value(), unused -> new ArrayList<>()).add(tree);
            });
            byLog.replaceAll((log, kinds) -> kinds.stream().sorted(Comparator.comparing(OrchardTree::id)).toList());
            return new Index(Map.copyOf(byLog), Map.copyOf(bySapling));
        });

    public static void reload(DataMapsUpdatedEvent event) {
        TREES_INDEX.reload(event);
    }

    static List<OrchardTree> forLog(BlockState state) { return TREES_INDEX.get().logs.getOrDefault(state.getBlock(), List.of()); }
    static OrchardTree forSapling(ResourceLocation id) { return TREES_INDEX.get().saplings.get(id); }

    static OrchardTree forDecayingLeaf(BlockState state) {
        if (state.getOptionalValue(LeavesBlock.DISTANCE).orElse(0) != LeavesBlock.DECAY_DISTANCE
            || state.getOptionalValue(LeavesBlock.PERSISTENT).orElse(true)) return null;
        return TREES_INDEX.get().saplings.values().stream().filter(tree -> tree.canopy(state))
            .min(Comparator.comparing(OrchardTree::id)).orElse(null);
    }

    static boolean isSapling(ItemStack stack) {
        return stack.is(ItemTags.SAPLINGS) || stack.getItem() instanceof BlockItem plant
            && plant.getBlock().builtInRegistryHolder().getData(TREES) != null;
    }

    public static void register(RegisterDataMapTypesEvent event) {
        MAPS.register(event);
    }
}
