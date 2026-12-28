package net.modcrafters.minecraft.industrialoverkill.logistics;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.item.DyeColor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import zone.moddev.mc.lib.api.automation.AddonCapabilities;
import zone.moddev.mc.lib.api.automation.AutomationInventory;
import zone.moddev.mc.lib.api.automation.ResourceGroup;
import zone.moddev.mc.lib.api.capabilities.IoMode;

/** Handler views are short-lived. Shared groups expose only their own slots or tanks. */
record PipePort(Address address, ResourceGroup<?> group, Object handler, int priority,
                Module puller, Module pusher, AutomationInventory inventory, int groupIndex,
                int unfilteredPullChannels, int unfilteredPushChannels) {
    DyeColor inputChannel() { return puller == null ? defaultChannel(true) : puller.channel(); }
    DyeColor outputChannel() { return pusher == null ? defaultChannel(false) : pusher.channel(); }
    DyeColor defaultChannel(boolean input) {
        return inventory == null ? DyeColor.BLACK : PipeModule.channel(inventory, groupIndex, -1, input);
    }

    // Only collars run their own add-ons. A machine with a standard pipe endpoint owns its scheduler.
    BlockPos storagePosition() {
        return machine() ? inventory.owner().getBlockPos() : address.target();
    }

    boolean machine() {
        return inventory != null && !(inventory.owner() instanceof CollarEntity);
    }

    boolean buffered() {
        return machine() && puller != null && resource().hasEndpoint();
    }
    boolean filteredInput() { return puller != null && puller.filtered(); }
    boolean filteredOutput() { return pusher != null && pusher.filtered(); }

    // Each port represents one column pair, but any sibling column can start a return trip.
    private static int unfilteredChannels(List<Module> modules) {
        int channels = 0;
        for (var module : modules)
            if (!module.filtered()) channels |= 1 << module.channel().getId();
        return channels;
    }

    boolean canReturnUnfilteredTo(PipePort source) {
        if (pusher == null && source.puller == null) return false;
        int outgoing = pusher == null ? 1 << outputChannel().getId() : unfilteredPushChannels;
        int incoming = source.puller == null ? 1 << source.inputChannel().getId() : source.unfilteredPullChannels;
        return (outgoing & incoming) != 0;
    }

    // The installed column identifies a module even when several faces share a machine group.
    record Module(AutomationInventory inventory, int group, int column, DyeColor channel, int batch) {
        boolean filtered() { return PipeModule.filtersCargo(inventory.filter(group, column)); }

        boolean accepts(ServerLevel level, Object value) {
            var filter = inventory.filter(group, column);
            if (filter.isEmpty()) return true;
            var rule = filter.getCapability(AddonCapabilities.FILTER);
            return rule != null && rule.supportsResource(filter, inventory.group(group).type())
                && rule.matches(filter, value, level.registryAccess());
        }
    }

    record Address(BlockPos pipe, Direction side, String group) {
        BlockPos target() { return pipe.relative(side); }
    }

    static void collect(ServerLevel level, CollarEntity collar, List<PipePort> ports) {
        collect(level, collar, ports, true);
    }

    static void collect(ServerLevel level, CollarEntity collar, List<PipePort> ports, boolean sync) {
        for (var side : Direction.values()) {
            var inventory = collar.configuration(side, sync);
            if (inventory == null) continue;
            if (sync) collar.syncConnector(side, inventory);
            for (int i = 0; i < inventory.groups().size(); i++) {
                resolve(level, collar, side, inventory, i, ports);
            }
        }
    }

    static PipePort find(ServerLevel level, Address address, DyeColor channel, PipeCargo<?, ?> cargo) {
        if (!level.hasChunkAt(address.pipe()) || !(level.getBlockEntity(address.pipe()) instanceof CollarEntity collar))
            return null;
        var inventory = collar.configuration(address.side());
        if (inventory == null) return null;
        int index = inventory.index(address.group());
        if (index < 0) return null;
        var ports = new ArrayList<PipePort>();
        resolve(level, collar, address.side(), inventory, index, ports);
        for (var port : ports)
            if (port.inputChannel() == channel && cargo.accepted(level, port))
                return port;
        return null;
    }

    static void resolve(ServerLevel level, CollarEntity collar, Direction side,
                                AutomationInventory inventory, int index, List<PipePort> ports) {
        var group = inventory.group(index);
        if (inventory.owner() != collar && !group.origin(inventory.owner().getBlockPos())
            .equals(collar.getBlockPos().relative(side))) return;
        var face = side.getOpposite();
        var resource = PipeResource.find(group.type().id());
        if (group.mode(face) == IoMode.DISABLED || resource == null) return;
        var address = new Address(collar.getBlockPos(), side, group.id());
        Object handler = inventory.owner() != collar ? group.port(face)
            : resource.handler(level, address.target(), face);
        if (handler == null) return;
        var pullers = new ArrayList<Module>();
        var pushers = new ArrayList<Module>();
        for (int i = 0; i < AutomationInventory.COLUMNS; i++) {
            var stack = inventory.addon(index, i);
            if (stack.isEmpty()) continue;
            var channel = PipeModule.channel(inventory, index, i, false);
            var spec = stack.getCapability(AddonCapabilities.TRANSFER);
            if (spec == null || !spec.accepts(group)) continue;
            if (inventory.owner() == collar && (spec.energyPerUnit() != 0 || spec.interval() != PipeModule.INTERVAL)) continue;
            var addon = stack.getCapability(AddonCapabilities.ADDON);
            if (addon == null || !addon.accepts(stack, group)) continue;
            var module = new Module(inventory, index, i, channel, spec.batch());
            if (spec.direction().canInsert()) pullers.add(new Module(inventory, index, i,
                PipeModule.channel(inventory, index, i, true), spec.batch()));
            if (spec.direction().canExtract()) pushers.add(module);
        }
        int pullChannels = unfilteredChannels(pullers);
        int pushChannels = unfilteredChannels(pushers);
        // A direction is passive only when no module owns it.
        if (pullers.isEmpty()) pullers.add(null);
        if (pushers.isEmpty()) pushers.add(null);
        for (var puller : pullers)
            for (var pusher : pushers)
                ports.add(new PipePort(address, group, handler, collar.priority(side), puller, pusher,
                    inventory, index, pullChannels, pushChannels));
    }

    IoMode mode() { return group.mode(address.side().getOpposite()); }
    PipeResource<?, ?> resource() { return PipeResource.find(group.type().id()); }

    boolean active() { return !machine() && (puller != null && mode().canInsert() || pusher != null && mode().canExtract()); }
    boolean acceptsInput(ServerLevel level, Object value) {
        return (inventory == null || inventory.acceptsResource(groupIndex, value)) && (puller == null || puller.accepts(level, value));
    }

    boolean acceptsOutput(ServerLevel level, Object value) {
        return (inventory == null || inventory.acceptsResource(groupIndex, value)) && (pusher == null || pusher.accepts(level, value));
    }
}
