package net.modcrafters.minecraft.industrialoverkill.logistics;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.capabilities.Capabilities;
import zone.moddev.mc.lib.api.automation.AddonCapabilities;
import zone.moddev.mc.lib.api.automation.AutomationInventory;
import zone.moddev.mc.lib.api.automation.ResourceGroup;
import zone.moddev.mc.lib.api.automation.ResourceType;
import zone.moddev.mc.lib.api.capabilities.IoMode;

/** Handler views are short-lived. Shared groups expose only their own slots or tanks. */
record PipePort(Address address, ResourceGroup<?> group, Object handler, int priority,
                Module puller, Module pusher) {
    // The installed column identifies a module even when several faces share a machine group.
    record Module(AutomationInventory inventory, int group, int column) {
        boolean filtered() { return !inventory.filter(group, column).isEmpty(); }

        boolean accepts(ServerLevel level, Object value) {
            var filter = inventory.filter(group, column);
            if (filter.isEmpty()) return true;
            var rule = filter.getCapability(AddonCapabilities.FILTER);
            return rule != null && rule.resource(filter) == inventory.group(group).type()
                && rule.matches(filter, value, level.registryAccess());
        }
    }

    record Address(BlockPos pipe, Direction side, String group) {
        BlockPos target() { return pipe.relative(side); }
    }

    static void collect(ServerLevel level, CollarEntity collar, List<PipePort> ports) {
        for (var side : Direction.values()) {
            var inventory = collar.configuration(side);
            if (inventory == null) continue;
            collar.syncConnector(side, inventory);
            for (int i = 0; i < inventory.groups().size(); i++) {
                var port = resolve(level, collar, side, inventory, i);
                if (port != null) ports.add(port);
            }
        }
    }

    static PipePort find(ServerLevel level, Address address) {
        if (!level.hasChunkAt(address.pipe()) || !(level.getBlockEntity(address.pipe()) instanceof CollarEntity collar))
            return null;
        var inventory = collar.configuration(address.side());
        if (inventory == null) return null;
        int index = inventory.index(address.group());
        return index < 0 ? null : resolve(level, collar, address.side(), inventory, index);
    }

    private static PipePort resolve(ServerLevel level, CollarEntity collar, Direction side,
                                    AutomationInventory inventory, int index) {
        var group = inventory.group(index);
        var face = side.getOpposite();
        if (group.mode(face) == IoMode.DISABLED || (group.type() != ResourceType.ITEMS
            && group.type() != ResourceType.FLUIDS)) return null;
        var address = new Address(collar.getBlockPos(), side, group.id());
        Object handler = inventory.owner() != collar ? group.port(face)
            : group.type() == ResourceType.ITEMS
                ? level.getCapability(Capabilities.ItemHandler.BLOCK, address.target(), face)
                : level.getCapability(Capabilities.FluidHandler.BLOCK, address.target(), face);
        if (handler == null) return null;
        Module puller = null, pusher = null;
        for (int i = 0; i < AutomationInventory.COLUMNS; i++) {
            switch (TransferModules.direction(inventory.addon(index, i))) {
                case INPUT -> puller = new Module(inventory, index, i);
                case OUTPUT -> pusher = new Module(inventory, index, i);
                default -> {}
            }
        }
        return new PipePort(address, group, handler, collar.priority(side), puller, pusher);
    }

    IoMode mode() { return group.mode(address.side().getOpposite()); }
    boolean items() { return group.type() == ResourceType.ITEMS; }

    boolean active() { return puller != null && mode().canInsert() || pusher != null && mode().canExtract(); }
    boolean acceptsInput(ServerLevel level, Object value) { return puller == null || puller.accepts(level, value); }
    boolean acceptsOutput(ServerLevel level, Object value) { return pusher == null || pusher.accepts(level, value); }
}
