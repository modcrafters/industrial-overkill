package net.modcrafters.minecraft.industrialoverkill.logistics;

import com.mojang.serialization.Codec;
import java.util.function.ToIntFunction;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import zone.moddev.mc.lib.api.capabilities.Transfer;

final class ItemPipeTransport implements PipeTransport<IItemHandler, ItemStack> {
    public int amount(ItemStack stack) { return stack.getCount(); }
    public ItemStack withAmount(ItemStack stack, int amount) { return stack.copyWithCount(amount); }
    public Object key(ItemStack stack) { return stack.getItem(); }
    public boolean matches(ItemStack a, ItemStack b) { return ItemStack.isSameItemSameComponents(a, b); }
    public Codec<ItemStack> codec() { return ItemStack.CODEC; }
    public StreamCodec<RegistryFriendlyByteBuf, ItemStack> streamCodec() { return ItemStack.STREAM_CODEC; }
    public ItemStack visual(ItemStack stack) { return stack.copyWithCount(1); }
    public ItemStack recovery(ItemStack stack, HolderLookup.Provider registries) { return stack.copy(); }

    public ItemStack extract(IItemHandler source, int limit, ToIntFunction<ItemStack> capacity) {
        for (int slot = 0; slot < source.getSlots(); slot++) {
            var offered = source.extractItem(slot, limit, true);
            if (offered.isEmpty()) continue;
            int count = capacity.applyAsInt(offered);
            if (count <= 0) continue;
            var taken = source.extractItem(slot, count, false);
            if (!taken.isEmpty()) return taken;
        }
        return null;
    }

    public int insert(IItemHandler target, ItemStack sample, int requested, boolean simulate) {
        if (!simulate) return requested - Transfer.insert(target, sample.copyWithCount(requested), false).getCount();
        // Simulate each slot once without offering oversized stacks.
        int free = 0;
        for (int slot = 0; slot < target.getSlots() && free < requested; slot++) {
            int offer = Math.min(sample.getMaxStackSize(), requested - free);
            free += offer - target.insertItem(slot, sample.copyWithCount(offer), true).getCount();
        }
        return free;
    }
}
