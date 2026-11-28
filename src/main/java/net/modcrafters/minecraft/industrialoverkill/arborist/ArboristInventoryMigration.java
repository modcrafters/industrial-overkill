package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.ArrayList;
import java.util.Set;
import com.mojang.serialization.Codec;
import net.minecraft.core.HolderLookup;
import net.minecraft.util.Unit;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import zone.moddev.mc.lib.api.capabilities.ItemInventories.Address;
import zone.moddev.mc.lib.machine.definition.MachineFeatureTypes;
import zone.moddev.mc.lib.machine.feature.FeatureHost;
import zone.moddev.mc.lib.machine.feature.MachineFeature;
import zone.moddev.mc.lib.machine.neoforge.DefinedMachineEntity;

public final class ArboristInventoryMigration implements MachineFeature<Unit> {
    private final String key;
    private final DefinedMachineEntity rig;
    private boolean pendingShears;

    private ArboristInventoryMigration(String key, DefinedMachineEntity rig) {
        this.key = key;
        this.rig = rig;
    }

    public static void register() {
        MachineFeatureTypes.register(FarmSupplies.id("arborist_inventory_migration"), Set.of(), (definition, host) -> {
            var layout = new ArrayList<Address>();
            for (int slot = 0; slot < 6; slot++) layout.add(new Address("output", slot));
            // Keep all nine old stacks accessible, even when the six new output slots are full.
            for (int slot = 0; slot < 3; slot++) layout.add(new Address("saplings", slot));
            ((DefinedMachineEntity) host).items.migrateLayout("output", layout);
            return new ArboristInventoryMigration(definition.id(), (DefinedMachineEntity) host);
        });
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
        var old = inventory.items("cutting_tools");
        var shears = old.peek(1);
        if (shears.isEmpty()) {
            pendingShears = false;
            return;
        }
        try (var tx = inventory.begin()) {
            if (inventory.items("collecting_tools").insert(1, shears, tx) == 0
                && inventory.items("output").insert(shears, tx) == 0) return;
            if (old.extract(1, 1, tx) == 1) {
                tx.commit();
                pendingShears = false;
            }
        }
    }
}
