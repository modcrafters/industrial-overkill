package net.modcrafters.minecraft.industrialoverkill.logistics;

import zone.moddev.mc.lib.machine.neoforge.MachinePorts;
import java.util.ArrayList;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;
import zone.moddev.mc.lib.api.automation.AutomationInventory;
import zone.moddev.mc.lib.api.automation.AutomationTransfers;

/** A cached face is stateless. Every operation rechecks the connection, inventory and installed filters. */
public final class PipeEndpoint<H, S> {
    /** Implement alongside the resource handler. Keep the supplied endpoint for this view only. */
    public interface Adapter<H, S> extends AutomationTransfers.Endpoint {
        PipeEndpoint<H, S> endpoint();

        @Override default H view(AutomationInventory inventory, int group, int column, boolean input) {
            return endpoint().view(new Scope(inventory, group, column, input));
        }

        @Override default boolean request(int max) { return endpoint().request(max); }
    }

    private final CollarEntity collar;
    private final Direction side;
    private final PipeResource<H, S> resource;
    private final Scope scope;
    record Scope(AutomationInventory inventory, int group, int column, boolean input) {}

    static void register(RegisterCapabilitiesEvent event) {
        PipeResource.ITEMS.registerEndpoint(event, Items::new);
        PipeResource.FLUIDS.registerEndpoint(event, Fluids::new);
    }

    PipeEndpoint(CollarEntity collar, Direction side, PipeResource<H, S> resource, Scope scope) {
        this.collar = collar;
        this.side = side;
        this.resource = resource;
        this.scope = scope;
    }

    private H view(Scope selection) {
        return resource.adapt(new PipeEndpoint<>(collar, side, resource, selection));
    }

    private ServerLevel server() {
        if (collar.isRemoved() || !(collar.getLevel() instanceof ServerLevel level)
            || !level.hasChunkAt(collar.getBlockPos().relative(side))) return null;
        var connection = LogisticsPipeBlock.connection(collar.getBlockState(), side);
        if (connection == LogisticsPipeBlock.Connection.BLOCKED || connection == LogisticsPipeBlock.Connection.PIPE
            || level.getBlockState(collar.getBlockPos().relative(side)).getBlock() instanceof LogisticsPipeBlock) return null;
        return level;
    }

    private PipePort selected(ServerLevel level, boolean input, Object sample) {
        var inventory = collar.configuration(side, false);
        if (inventory == null || scope != null && (scope.inventory != inventory || scope.input != input)) return null;
        var ports = new ArrayList<PipePort>();
        for (int i = 0; i < inventory.groups().size(); i++) {
            if (inventory.group(i).type() != resource.type() || scope != null && i != scope.group) continue;
            PipePort.resolve(level, collar, side, inventory, i, ports);
        }
        for (var port : ports) {
            var module = input ? port.puller() : port.pusher();
            if (scope != null && (module == null || module.column() != scope.column)) continue;
            if (input) {
                if (port.buffered() && port.mode().canInsert()) return port;
            } else if (port.mode().canExtract() && (scope == null
                ? inventory.acceptsResource(port.groupIndex(), sample) : port.acceptsOutput(level, sample))) return port;
        }
        return null;
    }

    /** Return the amount accepted without modifying the offered sample. */
    public int insert(S sample, boolean simulate) {
        var offered = new PipeCargo<>(resource, sample);
        var level = server();
        if (level == null || offered.empty()) return 0;
        var port = selected(level, false, offered.value());
        DyeColor channel;
        if (port == null) {
            // An eject-only neighbour need not expose storage of its own. Never bypass configured sides.
            if (scope != null || MachinePorts.at(level, collar.getBlockPos().relative(side)) != null) return 0;
            var inventory = collar.configuration(side, false);
            if (inventory != null && inventory.groups().stream().anyMatch(g -> g.type() == resource.type())) return 0;
            channel = DyeColor.BLACK;
        } else channel = scope == null ? port.defaultChannel(false) : port.outputChannel();
        var network = PipeNetwork.in(level);
        // Machine columns tick independently. Leave matching cargo for a filtered sender only
        // while that route actually has capacity. Simulation never reserves a shipment.
        if (scope != null && !port.filteredOutput()) {
            var others = new ArrayList<PipePort>();
            PipePort.resolve(level, collar, side, scope.inventory, scope.group, others);
            for (var other : others) {
                if (other.filteredOutput() && other.acceptsOutput(level, offered.value())
                    && network.insert(level, collar.getBlockPos(), side, offered, other.outputChannel(), other, true) > 0)
                    return 0;
            }
        }
        // An external capability caller has no associated pusher, even if the connector has one installed.
        return network.insert(level, collar.getBlockPos(), side, offered, channel, scope == null ? null : port, simulate);
    }

    private boolean request(int max) {
        var level = server();
        if (level == null || scope == null || !scope.input) return false;
        var target = selected(level, true, null);
        return target != null && PipeNetwork.in(level).request(level, target, max);
    }

    /** Return a detached payload, or null when no matching delivery is ready. */
    @SuppressWarnings("unchecked")
    public S take(int amount, boolean simulate) {
        var level = server();
        if (level == null || amount <= 0) return null;
        var target = selected(level, true, null);
        if (target == null) return null;
        var cargo = PipeNetwork.in(level).receive(level, target, amount, simulate);
        // receive checks resource identity before returning this registration's payload.
        return cargo == null ? null : (S) cargo.value();
    }

    private record Items(PipeEndpoint<IItemHandler, ItemStack> endpoint)
            implements IItemHandler, Adapter<IItemHandler, ItemStack> {
        public int getSlots() { return 1; }
        public int getSlotLimit(int slot) { return slot == 0 ? 64 : 0; }
        public boolean isItemValid(int slot, ItemStack stack) { return slot == 0 && !stack.isEmpty(); }
        public ItemStack getStackInSlot(int slot) { return extractItem(slot, Integer.MAX_VALUE, true); }

        public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            if (!isItemValid(slot, stack)) return stack;
            int count = endpoint.insert(stack.copyWithCount(Math.min(stack.getCount(), stack.getMaxStackSize())), simulate);
            return count == 0 ? stack : stack.copyWithCount(stack.getCount() - count);
        }

        public ItemStack extractItem(int slot, int amount, boolean simulate) {
            var stack = slot == 0 ? endpoint.take(amount, simulate) : null;
            return stack == null ? ItemStack.EMPTY : stack;
        }
    }

    private record Fluids(PipeEndpoint<IFluidHandler, FluidStack> endpoint)
            implements IFluidHandler, Adapter<IFluidHandler, FluidStack> {
        public int getTanks() { return 1; }
        public int getTankCapacity(int tank) { return tank == 0 ? Integer.MAX_VALUE : 0; }
        public boolean isFluidValid(int tank, FluidStack stack) { return tank == 0 && !stack.isEmpty(); }
        public FluidStack getFluidInTank(int tank) {
            return tank == 0 ? drain(Integer.MAX_VALUE, FluidAction.SIMULATE) : FluidStack.EMPTY;
        }

        public int fill(FluidStack stack, FluidAction action) {
            return stack.isEmpty() ? 0 : endpoint.insert(stack, action.simulate());
        }

        public FluidStack drain(FluidStack stack, FluidAction action) {
            if (stack.isEmpty() || !FluidStack.isSameFluidSameComponents(stack, getFluidInTank(0))) return FluidStack.EMPTY;
            return drain(stack.getAmount(), action);
        }

        public FluidStack drain(int amount, FluidAction action) {
            var stack = endpoint.take(amount, action.simulate());
            return stack == null ? FluidStack.EMPTY : stack;
        }
    }
}
