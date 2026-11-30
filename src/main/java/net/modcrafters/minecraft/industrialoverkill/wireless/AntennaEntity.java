package net.modcrafters.minecraft.industrialoverkill.wireless;

import java.math.BigInteger;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import net.neoforged.neoforge.capabilities.BlockCapabilityCache;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.items.ItemStackHandler;
import zone.moddev.mc.lib.api.capabilities.EnergyBuffer;
import zone.moddev.mc.lib.api.capabilities.IoMode;
import zone.moddev.mc.lib.api.redstone.RedstoneControl;
import zone.moddev.mc.lib.api.redstone.RedstoneOutput;
import zone.moddev.mc.lib.api.stats.Statistics;
import zone.moddev.mc.lib.api.stats.StatsProvider;
import zone.moddev.mc.lib.gui.WidgetAction;
import zone.moddev.mc.lib.gui.WidgetType;
import zone.moddev.mc.lib.gui.WidgetTypes;
import zone.moddev.mc.lib.gui.runtime.ScreenHost;
import zone.moddev.mc.lib.gui.value.ValueTypes;

public abstract class AntennaEntity extends BlockEntity implements ScreenHost, StatsProvider {
    public static final ResourceLocation TUNER = FarmSupplies.id("wireless_tuner");
    public static final WidgetAction<Integer> SELECT_CHANNEL = new WidgetAction<>(FarmSupplies.id("select_channel"),
        ByteBufCodecs.VAR_INT.cast(), 5, (context, id) -> {
            if (context.player().isSpectator() || id < 0 || id >= 16) return false;
            var color = DyeColor.byId(id);
            if (context.menu().blockEntity instanceof AntennaEntity antenna) {
                antenna.tune(color);
                return true;
            }
            return context.menu().blockEntity instanceof ScreenHost host && WirelessUpgrades.tune(host, color);
        });
    private final ItemStackHandler emptyInventory = new ItemStackHandler(0);
    private static final int LIGHT_HOLD_TICKS = 10;
    final EnergyBuffer buffer;
    final WirelessTier tier;
    private final EnumMap<Direction, BlockCapabilityCache<IEnergyStorage, Direction>> neighbors = new EnumMap<>(Direction.class);
    private DyeColor channel = DyeColor.WHITE;
    private int lightTicks;
    int lastTransfer;
    final RedstoneControl redstone;

    // The original saved type covered both blocks. Its factory also upgrades existing receivers on load.
    static AntennaEntity create(BlockPos pos, BlockState state) {
        return state.getBlock() instanceof AntennaBlock.Emitter ? new EmitterEntity(pos, state) : new ReceiverEntity(pos, state);
    }

    AntennaEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, String signalId, String signalLabel) {
        super(type, pos, state);
        tier = ((AntennaBlock) state.getBlock()).tier;
        buffer = new EnergyBuffer(tier.bufferCapacity(), tier.rate).onChange(this::setChanged);
        redstone = new RedstoneControl(this, List.of(new RedstoneOutput(signalId, Component.translatable(signalLabel),
            Component.translatable(signalLabel + ".help"), 0x9999d1, Optional.empty(),
            () -> (15 * lastTransfer + tier.rate - 1) / tier.rate)));
    }

    static void registerScreen() {
        WidgetTypes.GLOBAL.register(TUNER, new WidgetType(Set.of(ValueTypes.WHOLE), widget -> {}, List.of(SELECT_CHANNEL)));
    }

    public boolean emitter() { return getBlockState().getBlock() instanceof AntennaBlock.Emitter; }
    public DyeColor channel() { return channel; }
    public void tune(DyeColor color) {
        channel = color;
        setChanged();
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    IEnergyStorage inputPort(Direction side) {
        if (!emitter() || side != getBlockState().getValue(BlockStateProperties.FACING).getOpposite()) return null;
        return buffer.view(IoMode.INPUT);
    }

    final IEnergyStorage neighbor(Direction side) {
        return neighbors.computeIfAbsent(side, face -> BlockCapabilityCache.create(Capabilities.EnergyStorage.BLOCK,
            (ServerLevel) level, worldPosition.relative(face), face.getOpposite())).getCapability();
    }

    final BlockState activityState(boolean transferred) {
        lightTicks = transferred ? LIGHT_HOLD_TICKS : Math.max(0, lightTicks - 1);
        return getBlockState().setValue(BlockStateProperties.LIT, lightTicks > 0);
    }

    abstract void tick();
    public abstract Component getStatus();
    public abstract long getTotalTransferred();
    public int getChannelId() { return channel().getId(); }
    public int getTransfer() { return lastTransfer; }
    public int getTransferLimit() { return tier.rate; }
    @Override public ItemStackHandler screenItems() { return emptyInventory; }
    @Override public EnergyBuffer screenEnergy() { return buffer; }
    @Override public RedstoneControl screenRedstone() { return redstone; }
    @Override public List<StatsProvider> screenStats() { return List.of(this); }
    @Override public Statistics statistics() {
        var total = BigInteger.valueOf(getTotalTransferred());
        var fe = Component.literal("FE");
        return new Statistics(getBlockState().getBlock().getName(), List.of(
            new Statistics.Row(emitter() ? "sent" : "received", Component.translatable(emitter() ? "wireless.output" : "wireless.input"), new Statistics.Counter(total, 20), fe, 1, true),
            new Statistics.Row("limit", Component.translatable("wireless.limit"),
                new Statistics.Rate(BigInteger.valueOf(tier.rate), 1), fe, 0, true),
            new Statistics.Row("total", Component.translatable(emitter() ? "wireless.total" : "wireless.total_received"), new Statistics.Rate(total, 1), fe, 0, false)));
    }

    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("channel", channel.getId());
        tag.put("redstone_control", redstone.save(registries));
        tag.putInt("energy", (int) buffer.stored());
    }
    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        channel = DyeColor.byId(tag.getInt("channel"));
        redstone.load(tag.getCompound("redstone_control"), registries);
        buffer.setStored(tag.getInt("energy"));
    }
    @Override protected void collectImplicitComponents(DataComponentMap.Builder builder) {
        super.collectImplicitComponents(builder);
        builder.set(WirelessPower.CHANNEL.get(), channel);
    }
    @Override protected void applyImplicitComponents(DataComponentInput input) {
        super.applyImplicitComponents(input);
        channel = input.getOrDefault(WirelessPower.CHANNEL.get(), DyeColor.WHITE);
    }
    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        tag.putInt("channel", channel.getId());
        tag.put("redstone_control", redstone.save(registries));
        return tag;
    }
    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
}
