package net.modcrafters.minecraft.industrialoverkill.arborist;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.fluids.FluidType;

/** A single-fluid reservoir. Only a successful woodpecker pickup can drain it. */
public final class TreeTapEntity extends BlockEntity {
    public static final int CAPACITY = FluidType.BUCKET_VOLUME;
    public static final int DRIP_TICKS = 14;
    private int amount;
    private int elapsed;
    private int retryDelay;
    private long dripTick = -1;

    TreeTapEntity(BlockPos pos, BlockState state) {
        super(TreeTapBlock.entityType(), pos, state);
    }

    public int amount() { return amount; }

    /** One-shot visual for a successful draw. Never replay a drop from a saved chunk. */
    public float dripAge(float partialTick) {
        if (dripTick < 0 || level == null || amount == 0 || amount == CAPACITY || getBlockState().getValue(TreeTapBlock.DRY))
            return -1;
        return level.getGameTime() - dripTick + partialTick;
    }

    /** Average mB/t over a drip cycle, so slower species don't flicker between zero and one. */
    public record Readings(int buffer, int remaining, double productionRate) {}

    public Readings readings(ServerLevel level) {
        var support = TreeTapBlock.support(level, worldPosition, getBlockState());
        if (support == null) return new Readings(amount, -1, 0);
        int remaining = SapReserves.remaining(level, support.root());
        double rate = remaining > 0 && amount < CAPACITY && retryDelay == 0 ? 1.0 / support.interval() : 0;
        return new Readings(amount, remaining, rate);
    }

    /** Live reserve shared by all taps on this tree. Negative when the support is unavailable. */
    public int remainingSap(ServerLevel level) {
        return readings(level).remaining();
    }

    boolean ready(ServerLevel level) {
        if (amount == 0) return false;
        var support = TreeTapBlock.support(level, worldPosition, getBlockState());
        return support != null && (amount == CAPACITY || SapReserves.remaining(level, support.root()) == 0);
    }

    void tick(ServerLevel level, BlockState state) {
        // A second tap can exhaust the tree while this one is full. Keep the lamp independent of the gauge.
        if ((level.getGameTime() + worldPosition.asLong()) % 20 == 0) {
            int remaining = remainingSap(level);
            if (remaining >= 0 && state.getValue(TreeTapBlock.DRY) != (remaining == 0)) {
                state = state.setValue(TreeTapBlock.DRY, remaining == 0);
                level.setBlock(worldPosition, state, Block.UPDATE_CLIENTS);
            }
        }
        if (amount == CAPACITY) return;
        if (retryDelay > 0) {
            retryDelay--;
            return;
        }
        var support = TreeTapBlock.support(level, worldPosition, state);
        if (support == null) return;
        if (elapsed < support.interval() - 1) {
            elapsed++;
            level.blockEntityChanged(worldPosition);
            return;
        }
        if (!SapReserves.draw(level, support.root(), 1)) {
            retryDelay = 19;
            return;
        }
        // Save fractional progress without notifying neighboring comparators on every drip.
        level.blockEntityChanged(worldPosition);
        elapsed = 0;
        amount++;
        // Group rapid draws into visible drops. Send the level and the animation in one update.
        int period = DRIP_TICKS + 3 * Math.min(5, support.interval());
        long now = level.getGameTime();
        boolean drip = amount < CAPACITY && (dripTick < 0 || now - dripTick >= period);
        if (drip) dripTick = now;
        updateFill(level, state, drip);
    }

    void empty(Level level) {
        amount = elapsed = 0;
        dripTick = -1;
        updateFill(level, getBlockState(), true);
        setChanged();
    }

    private void updateFill(Level level, BlockState state, boolean sync) {
        int fill = amount * 4 / CAPACITY;
        if (state.getValue(TreeTapBlock.FILL) != fill) {
            level.setBlock(worldPosition, state.setValue(TreeTapBlock.FILL, fill), Block.UPDATE_CLIENTS);
        } else if (sync) {
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
        }
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        tag.putInt("Sap", amount);
        if (dripTick >= 0) tag.putLong("DripTick", dripTick);
        return tag;
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("Sap", amount);
        tag.putInt("Elapsed", elapsed);
    }

    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        amount = Math.clamp(tag.getInt("Sap"), 0, CAPACITY);
        elapsed = Math.clamp(tag.getInt("Elapsed"), 0, Integer.MAX_VALUE - 1);
        dripTick = tag.contains("DripTick") ? tag.getLong("DripTick") : -1;
    }
}
