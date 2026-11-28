package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.ArrayList;
import java.util.Set;
import com.mojang.serialization.Codec;
import net.minecraft.util.Unit;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import zone.moddev.mc.lib.api.capabilities.ItemInventories.Address;
import zone.moddev.mc.lib.machine.definition.MachineFeatureTypes;
import zone.moddev.mc.lib.machine.feature.MachineFeature;
import zone.moddev.mc.lib.machine.neoforge.DefinedMachineEntity;

public record ArboristInventoryMigration(String key) implements MachineFeature<Unit> {
    public static void register() {
        MachineFeatureTypes.register(FarmSupplies.id("arborist_inventory_migration"), Set.of(), (definition, host) -> {
            var layout = new ArrayList<Address>();
            for (int slot = 0; slot < 6; slot++) layout.add(new Address("output", slot));
            // Keep all nine old stacks accessible, even when the six new output slots are full.
            for (int slot = 0; slot < 3; slot++) layout.add(new Address("saplings", slot));
            ((DefinedMachineEntity) host).items.migrateLayout("output", layout);
            return new ArboristInventoryMigration(definition.id());
        });
    }

    @Override public Codec<Unit> codec() { return Unit.CODEC; }
    @Override public Unit state() { return Unit.INSTANCE; }
    @Override public void restore(Unit ignored) {}
}
