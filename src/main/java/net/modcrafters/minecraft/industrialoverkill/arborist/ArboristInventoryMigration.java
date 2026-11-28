package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import com.mojang.serialization.Codec;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.Unit;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import zone.moddev.mc.lib.api.capabilities.ItemInventories.Address;
import zone.moddev.mc.lib.machine.definition.MachineFeatureTypes;
import zone.moddev.mc.lib.machine.feature.FeatureHost;
import zone.moddev.mc.lib.machine.feature.MachineFeature;
import zone.moddev.mc.lib.machine.neoforge.DefinedMachineEntity;
import zone.moddev.mc.lib.machine.neoforge.MachineContent;
import zone.moddev.mc.lib.api.automation.AutomationInventory;

public final class ArboristInventoryMigration implements MachineFeature<Unit> {
    private final String key;
    private final DefinedMachineEntity rig;
    private boolean pendingShears;

    private ArboristInventoryMigration(String key, DefinedMachineEntity rig) {
        this.key = key;
        this.rig = rig;
    }

    public static void register() {
        MachineContent.registerEntityFactory(FarmSupplies.id("arborist_rig"), (type, pos, state, definition, recipes) ->
            new DefinedMachineEntity(type, pos, state, definition, recipes) {
                @Override protected CompoundTag migrateMachineData(CompoundTag data, HolderLookup.Provider registries) {
                    return migrateToolGroups(super.migrateMachineData(data, registries));
                }
            });
        MachineFeatureTypes.register(FarmSupplies.id("arborist_inventory_migration"), Set.of(), (definition, host) -> {
            var layout = new ArrayList<Address>();
            for (int slot = 0; slot < 6; slot++) layout.add(new Address("output", slot));
            // Keep all nine old stacks accessible, even when the six new output slots are full.
            for (int slot = 0; slot < 3; slot++) layout.add(new Address("saplings", slot));
            var rig = (DefinedMachineEntity) host;
            rig.items.migrateLayout("output", layout);
            rig.items.migrateLayout("cutting_tools", List.of(new Address("tools", 0), new Address("tools", 4)));
            rig.items.migrateLayout("collecting_tools", List.of(new Address("tools", 2), new Address("tools", 1), new Address("tools", 3)));
            return new ArboristInventoryMigration(definition.id(), rig);
        });
    }

    private static CompoundTag migrateToolGroups(CompoundTag data) {
        var saved = data.getCompound("items").getCompound("Inventories");
        if (!saved.contains("cutting_tools") && !saved.contains("collecting_tools")) return data;
        var copy = data.copy();
        var inventories = copy.getCompound("items").getCompound("Inventories");
        // Rigs from before Hive Care have the same collector layout without its final bottle slot.
        var collectors = inventories.getCompound("collecting_tools");
        if (collectors.getInt("Size") == 2) collectors.putInt("Size", 3);
        normalizeSlotIds(inventories, "cutting_tools", List.of("axe/0", "leaf_shears/0"));
        normalizeSlotIds(inventories, "collecting_tools", List.of("containers/0", "fruit_shears/0", "bottles/0"));
        mergeAutomation(copy.getCompound("automation"));
        return copy;
    }

    // MMDLib's layout migration recognizes positional IDs. Translate only known old member IDs.
    private static void normalizeSlotIds(CompoundTag inventories, String group, List<String> members) {
        var saved = inventories.getCompound(group);
        for (String list : List.of("Items", "Recovery")) {
            for (var value : saved.getList(list, Tag.TAG_COMPOUND)) {
                var entry = (CompoundTag) value;
                int slot = members.indexOf(entry.getString("SlotId"));
                if (slot >= 0) {
                    entry.putInt("Slot", slot);
                    entry.putString("SlotId", group + "/" + slot);
                }
            }
        }
    }

    private static void mergeAutomation(CompoundTag automation) {
        var groups = automation.getCompound("groups");
        if (groups.contains("tools")) return;
        String first = groups.contains("collecting_tools") ? "collecting_tools" : "cutting_tools";
        if (!groups.contains(first)) return;
        var tools = groups.getCompound(first);
        groups.put("tools", tools);
        groups.remove(first);
        var transfers = automation.getCompound("transfers");
        int columns = AutomationInventory.COLUMNS;
        for (int i = 0; i < columns; i++) moveTransfer(transfers, first + "/" + i, "tools/" + i);
        var cutting = groups.getCompound("cutting_tools");
        var sides = cutting.getCompound("sides");
        for (String face : sides.getAllKeys())
            if ("input".equals(sides.getString(face))) tools.getCompound("sides").putString(face, "input");
        var from = cutting.getList("contents", Tag.TAG_COMPOUND);
        var to = tools.getList("contents", Tag.TAG_COMPOUND);
        // Keep add-ons paired with their filters and pending transfers. MMDLib recovers overflow on break.
        if (from.size() != 2 * columns || to.size() != 2 * columns) return;
        int dest = 0;
        for (int i = 0; i < columns; i++) {
            String source = "cutting_tools/" + i;
            if (from.getCompound(i).isEmpty() && from.getCompound(i + columns).isEmpty() && !transfers.contains(source)) continue;
            while (dest < columns && (!to.getCompound(dest).isEmpty() || !to.getCompound(dest + columns).isEmpty()
                || transfers.contains("tools/" + dest))) dest++;
            if (dest == columns) break;
            to.set(dest, from.set(i, new CompoundTag()));
            to.set(dest + columns, from.set(i + columns, new CompoundTag()));
            moveTransfer(transfers, source, "tools/" + dest);
            dest++;
        }
    }

    private static void moveTransfer(CompoundTag transfers, String from, String to) {
        if (transfers.contains(from)) {
            transfers.put(to, transfers.getCompound(from));
            transfers.remove(from);
        }
    }

    @Override public String key() { return key; }
    @Override public Codec<Unit> codec() { return Unit.CODEC; }
    @Override public Unit state() { return Unit.INSTANCE; }
    @Override public void restore(Unit ignored) {}

    @Override public void restoreResources(HolderLookup.Provider registries) { pendingShears = true; }
    @Override public void suspended(FeatureHost host) { tick(host); }

    @Override public void tick(FeatureHost host) {
        if (!pendingShears) return;
        var inventory = rig.resources();
        var tools = inventory.items("tools");
        var shears = tools.peek(4);
        if (shears.isEmpty()) {
            pendingShears = false;
            return;
        }
        try (var tx = inventory.begin()) {
            if (tools.insert(1, shears, tx) == 0
                && inventory.items("output").insert(shears, tx) == 0) return;
            if (tools.extract(4, 1, tx) == 1) {
                tx.commit();
                pendingShears = false;
            }
        }
    }
}
