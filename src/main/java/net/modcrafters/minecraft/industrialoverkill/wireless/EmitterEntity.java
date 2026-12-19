package net.modcrafters.minecraft.industrialoverkill.wireless;

import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

public final class EmitterEntity extends AntennaEntity implements TransmitterState.Source {
    private final TransmitterState transmitter = new TransmitterState(this);
    @Override public TransmitterState transmitter() { return transmitter; }
    private int sent;
    private long totalSent;
    private long pendingRefund;

    EmitterEntity(BlockPos pos, BlockState state) {
        super(WirelessPower.ANTENNA.get(), pos, state, "transmission", "wireless.output");
    }

    @Override void tick() {
        if (pendingRefund > 0) pendingRefund -= buffer.refund(pendingRefund);
        lastTransfer = sent;
        sent = 0;
        var before = getBlockState();
        var after = activityState(lastTransfer > 0);
        if (before != after) level.setBlock(worldPosition, after, Block.UPDATE_CLIENTS);
        redstone.tick();
        if (redstone.paused()) {
            transmitter.updateReceivers(Set.of());
            return;
        }
        var mount = before.getValue(BlockStateProperties.FACING).getOpposite();
        int space = buffer.receiveEnergy(tier.rate, true);
        if (space > 0) {
            var source = neighbor(mount);
            if (source != null && source.canExtract())
                buffer.insert(source.extractEnergy(space, false), false);
        }
        var color = channel();
        WirelessGrid.emit(this, color, tier, wanted -> {
            int power = (int) buffer.extract(wanted, false);
            if (power > 0) {
                sent += power;
                totalSent += power;
                setChanged();
            }
            return power;
        }, rejected -> {
            pendingRefund += rejected - buffer.refundExtraction(rejected);
            sent -= rejected;
            totalSent -= rejected;
            setChanged();
        }, () -> channel() == color && !redstone.paused());
    }

    public Set<BlockPos> linkedReceivers() { return transmitter.receivers(); }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = super.getUpdateTag(registries);
        transmitter.write(tag);
        return tag;
    }

    @Override public long getTotalTransferred() { return totalSent; }
    @Override public Component getStatus() {
        return redstone.paused() ? Component.translatable("wireless.paused") : Component.translatable("wireless.flow", lastTransfer);
    }
    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putLong("total_sent", totalSent);
        tag.putLong("wireless_refund", pendingRefund);
    }
    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        transmitter.read(tag);
        totalSent = Math.max(0, tag.getLong("total_sent"));
        pendingRefund = Math.max(0, tag.getLong("wireless_refund"));
    }
}
