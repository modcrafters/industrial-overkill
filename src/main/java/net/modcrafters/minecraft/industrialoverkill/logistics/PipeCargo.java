package net.modcrafters.minecraft.industrialoverkill.logistics;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;
import zone.moddev.mc.lib.api.automation.ResourceType;
import zone.moddev.mc.lib.api.capabilities.Transfer;
import zone.moddev.mc.lib.machine.neoforge.MachineRecoveryItem;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.*;

/** Exactly one stack is owned by the shipment from extraction until acceptance. */
record PipeCargo(ItemStack item, FluidStack fluid) {
    boolean items() { return !item.isEmpty(); }
    boolean empty() { return item.isEmpty() && fluid.isEmpty(); }

    /** One compatible resource at a time, so different stacks cannot both claim the same empty slot. */
    static final class Pending {
        private PipeCargo sample;
        private int count;

        void add(PipeCargo cargo) {
            if (sample == null) sample = cargo;
            count += cargo.items() ? cargo.item.getCount() : cargo.fluid.getAmount();
        }
    }

    static PipeCargo extract(ServerLevel level, PipePort from, PipePort to, Pending pending) {
        if (from.items()) {
            var source = (IItemHandler) from.handler();
            for (int slot = 0; slot < source.getSlots(); slot++) {
                var offered = source.extractItem(slot, TransferModules.ITEM_BATCH, true);
                if (offered.isEmpty() || !from.acceptsOutput(level, offered)) continue;
                int count = new PipeCargo(offered, FluidStack.EMPTY).space(level, to, pending);
                if (count <= 0) continue;
                var taken = source.extractItem(slot, count, false);
                if (!taken.isEmpty()) return new PipeCargo(taken, FluidStack.EMPTY);
            }
        } else {
            var source = (IFluidHandler) from.handler();
            for (int tank = 0; tank < source.getTanks(); tank++) {
                var sample = source.getFluidInTank(tank);
                if (sample.isEmpty()) continue;
                var offered = source.drain(sample.copyWithAmount(Math.min(sample.getAmount(),
                    TransferModules.FLUID_BATCH)), SIMULATE);
                if (offered.isEmpty() || !from.acceptsOutput(level, offered)) continue;
                int amount = new PipeCargo(ItemStack.EMPTY, offered).space(level, to, pending);
                if (amount <= 0) continue;
                var taken = source.drain(offered.copyWithAmount(Math.min(amount, offered.getAmount())), EXECUTE);
                if (!taken.isEmpty()) return new PipeCargo(ItemStack.EMPTY, taken);
            }
        }
        return null;
    }

    private boolean accepted(ServerLevel level, PipePort destination) {
        return destination != null && destination.items() == items() && destination.mode().canInsert()
            && destination.acceptsInput(level, items() ? item : fluid);
    }

    int space(ServerLevel level, PipePort destination, Pending pending) {
        if (!accepted(level, destination)) return 0;
        int reserved = pending == null ? 0 : pending.count;
        if (items()) {
            if (pending != null && !ItemStack.isSameItemSameComponents(item, pending.sample.item)) return 0;
            // Simulate each slot only once and never offer an oversized stack to a third-party handler.
            var target = (IItemHandler) destination.handler();
            int free = 0;
            for (int slot = 0; slot < target.getSlots() && free < reserved + item.getCount(); slot++) {
                int offer = Math.min(item.getMaxStackSize(), reserved + item.getCount() - free);
                free += offer - target.insertItem(slot, item.copyWithCount(offer), true).getCount();
            }
            return Math.max(0, free - reserved);
        }
        if (pending != null && !FluidStack.isSameFluidSameComponents(fluid, pending.sample.fluid)) return 0;
        int free = ((IFluidHandler) destination.handler()).fill(fluid.copyWithAmount(reserved + fluid.getAmount()), SIMULATE);
        return Math.max(0, free - reserved);
    }

    void deliver(ServerLevel level, PipePort destination) {
        if (!accepted(level, destination)) return;
        if (items()) {
            var rest = Transfer.insert((IItemHandler) destination.handler(), item.copy(), false);
            item.shrink(item.getCount() - rest.getCount());
        } else {
            fluid.shrink(((IFluidHandler) destination.handler()).fill(fluid.copy(), EXECUTE));
        }
    }

    CompoundTag save(HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        if (items()) tag.put("item", item.save(registries));
        else tag.put("fluid", fluid.save(registries));
        return tag;
    }

    static PipeCargo load(CompoundTag tag, HolderLookup.Provider registries) {
        return new PipeCargo(ItemStack.parseOptional(registries, tag.getCompound("item")),
            FluidStack.parseOptional(registries, tag.getCompound("fluid")));
    }

    void drop(ServerLevel level, BlockPos pos) {
        if (items()) {
            Block.popResource(level, pos, item);
            return;
        }
        var entry = new CompoundTag();
        entry.putString("type", ResourceType.FLUIDS.id().toString());
        entry.put("data", save(level.registryAccess()));
        var resources = new ListTag();
        resources.add(entry);
        var payload = new CompoundTag();
        payload.put("resources", resources);
        Block.popResource(level, pos, MachineRecoveryItem.create(payload));
    }
}
