package net.modcrafters.minecraft.industrialoverkill.wireless;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import zone.moddev.mc.lib.machine.neoforge.FeatureSync;

/** Routing information sent to players tracking a placed or installed transmitter. */
public final class TransmitterState {
    public interface Source {
        TransmitterState transmitter();
    }

    private final BlockEntity owner;
    private Set<BlockPos> receivers = Set.of();
    private DyeColor installedChannel;
    private int installedRange;

    public TransmitterState(BlockEntity owner) { this.owner = owner; }
    public BlockEntity owner() { return owner; }
    public Set<BlockPos> receivers() { return receivers; }
    public DyeColor channel() {
        return owner instanceof EmitterEntity antenna ? antenna.channel() : installedChannel;
    }

    public AABB workBounds() {
        int range = owner instanceof EmitterEntity antenna ? antenna.tier.range : installedRange;
        return WirelessPower.workBounds(owner.getBlockPos(), range);
    }

    void installedRadio(ItemStack stack) {
        DyeColor channel = stack.isEmpty() ? null : WirelessPower.channel(stack);
        var transfer = WirelessPower.radio(stack);
        int range = transfer == null ? 0 : WirelessPower.tier(transfer).range;
        if (channel == installedChannel && range == installedRange) return;
        installedChannel = channel;
        installedRange = range;
        receivers = Set.of();
        FeatureSync.send(owner);
    }

    public void updateReceivers(Set<BlockPos> positions) {
        if (receivers.equals(positions)) return;
        receivers = positions;
        FeatureSync.send(owner);
    }

    public void write(CompoundTag tag) {
        if (installedChannel != null) {
            tag.putInt("transmitter_channel", installedChannel.getId());
            tag.putInt("transmitter_range", installedRange);
        }
        tag.putLongArray("linked_receivers", receivers.stream().mapToLong(BlockPos::asLong).toArray());
    }

    public void read(CompoundTag tag) {
        installedChannel = tag.contains("transmitter_channel") ? DyeColor.byId(tag.getInt("transmitter_channel")) : null;
        installedRange = tag.contains("transmitter_range") ? tag.getInt("transmitter_range") : WirelessTier.I.range;
        receivers = Arrays.stream(tag.getLongArray("linked_receivers")).mapToObj(BlockPos::of).collect(Collectors.toUnmodifiableSet());
    }
}
