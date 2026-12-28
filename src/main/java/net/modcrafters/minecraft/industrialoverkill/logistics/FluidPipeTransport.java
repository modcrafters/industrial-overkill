package net.modcrafters.minecraft.industrialoverkill.logistics;

import com.mojang.serialization.Codec;
import java.util.function.ToIntFunction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import zone.moddev.mc.lib.api.automation.ResourceType;
import zone.moddev.mc.lib.machine.neoforge.MachineRecoveryItem;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

final class FluidPipeTransport implements PipeTransport<IFluidHandler, FluidStack> {
    public int amount(FluidStack stack) { return stack.getAmount(); }
    public FluidStack withAmount(FluidStack stack, int amount) { return stack.copyWithAmount(amount); }
    public Object key(FluidStack stack) { return stack.getFluid(); }
    public boolean matches(FluidStack a, FluidStack b) { return FluidStack.isSameFluidSameComponents(a, b); }
    public Codec<FluidStack> codec() { return FluidStack.CODEC; }
    public StreamCodec<RegistryFriendlyByteBuf, FluidStack> streamCodec() { return FluidStack.STREAM_CODEC; }

    public FluidStack extract(IFluidHandler source, int limit, ToIntFunction<FluidStack> capacity) {
        for (int tank = 0; tank < source.getTanks(); tank++) {
            var sample = source.getFluidInTank(tank);
            if (sample.isEmpty()) continue;
            var offered = source.drain(sample.copyWithAmount(Math.min(sample.getAmount(), limit)), SIMULATE);
            if (offered.isEmpty()) continue;
            int amount = capacity.applyAsInt(offered);
            if (amount <= 0) continue;
            var taken = source.drain(offered.copyWithAmount(amount), EXECUTE);
            if (!taken.isEmpty()) return taken;
        }
        return null;
    }

    public int insert(IFluidHandler target, FluidStack sample, int requested, boolean simulate) {
        return target.fill(sample.copyWithAmount(requested), simulate ? SIMULATE : EXECUTE);
    }

    public ItemStack recovery(FluidStack stack, HolderLookup.Provider registries) {
        var data = new CompoundTag();
        data.put("fluid", stack.save(registries));
        var entry = new CompoundTag();
        entry.putString("type", ResourceType.FLUIDS.id().toString());
        entry.put("data", data);
        var resources = new ListTag();
        resources.add(entry);
        var payload = new CompoundTag();
        payload.put("resources", resources);
        return MachineRecoveryItem.create(payload);
    }
}
