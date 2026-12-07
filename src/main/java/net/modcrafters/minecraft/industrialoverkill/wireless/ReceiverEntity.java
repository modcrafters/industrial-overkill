package net.modcrafters.minecraft.industrialoverkill.wireless;

import zone.moddev.mc.lib.api.automation.LinkedWirelessGrid;

import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.Containers;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import zone.moddev.mc.lib.gui.WidgetAction;
import zone.moddev.mc.lib.gui.WidgetType;
import zone.moddev.mc.lib.gui.WidgetTypes;
import zone.moddev.mc.lib.gui.value.ValueTypes;

public final class ReceiverEntity extends AntennaEntity {
    private static final Direction[] SIDES = Direction.values();
    public static final ResourceLocation PORTS = FarmSupplies.id("wireless_ports");
    // Bits 0 through 2 identify the world face. Bit 3 requests a connection (clear requests disconnection).
    public static final int CONNECT = 8;
    public static final WidgetAction<Integer> SET_PORT = new WidgetAction<>(FarmSupplies.id("set_wireless_port"),
        ByteBufCodecs.VAR_INT.cast(), 5, (context, request) -> {
            int face = request & 7;
            if (context.player().isSpectator() || !(context.menu().blockEntity instanceof ReceiverEntity receiver)
                || request < 0 || request >= 16 || face >= SIDES.length) return false;
            return receiver.setConnection(Direction.from3DDataValue(face), (request & CONNECT) != 0, context.player());
        });
    private final NonNullList<ItemStack> extra = NonNullList.withSize(5, ItemStack.EMPTY);
    private final LinkedWirelessGrid.Link link = new LinkedWirelessGrid.Link();
    private int faces, available, nextSide;

    ReceiverEntity(BlockPos pos, BlockState state) {
        super(WirelessPower.RECEIVER_TYPE.get(), pos, state, "reception", "wireless.input");
    }

    static void registerPorts() {
        WidgetTypes.GLOBAL.register(PORTS, new WidgetType(Set.of(ValueTypes.WHOLE), widget -> {}, List.of(SET_PORT)));
    }

    @Override public void tune(DyeColor color) {
        link.source = null;
        super.tune(color);
    }

    public int getPortState() { return faces | (available << 6); }
    public static int receiversNeeded(int state) { return Math.max(1, Integer.bitCount(state & 63)); }

    public enum PortAction { DISCONNECT, CONNECT_INCLUDED, CONNECT_PAID, MISSING_RECEIVER }

    public static PortAction portAction(int state, Direction side, boolean hasSpare) {
        int configured = state & 63;
        if ((configured & (1 << side.get3DDataValue())) != 0) return PortAction.DISCONNECT;
        if (configured == 0) return PortAction.CONNECT_INCLUDED;
        return hasSpare ? PortAction.CONNECT_PAID : PortAction.MISSING_RECEIVER;
    }

    int spareSlot(Player player) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++)
            if (inventory.getItem(slot).is(getBlockState().getBlock().asItem())) return slot;
        return -1;
    }

    @Override public long getTotalTransferred() { return link.totalReceived; }
    @Override public Component getStatus() {
        if (redstone.paused()) return Component.translatable("wireless.receiver.paused");
        if (faces == 0) return Component.translatable("wireless.choose_face");
        if ((faces & available) == 0) return Component.translatable("wireless.waiting_machine");
        if (link.source == null) return Component.translatable("wireless.no_link");
        int distance = (int) Math.ceil(Math.sqrt(worldPosition.distSqr(link.source)));
        return Component.translatable("wireless.link", distance, lastTransfer);
    }

    @Override void tick() {
        var before = getBlockState();
        lastTransfer = link.received;
        var after = activityState(lastTransfer > 0);
        redstone.tick();
        int live = 0;
        int remaining = redstone.paused() ? 0 : (int) Math.min(buffer.stored(), tier.rate);
        for (int i = 0; i < SIDES.length; i++) {
            Direction side = SIDES[(nextSide + i) % SIDES.length];
            int bit = 1 << side.get3DDataValue();
            var port = neighbor(side);
            boolean connected = port != null && port.canReceive();
            if (connected) live |= bit;
            boolean wired = connected && (faces & bit) != 0;
            after = after.setValue(PipeBlock.PROPERTY_BY_DIRECTION.get(side), wired);
            if (wired && remaining > 0) {
                int delivered = port.receiveEnergy(remaining, false);
                remaining -= delivered;
                buffer.extract(delivered, false);
            }
        }
        nextSide = (nextSide + 1) % SIDES.length;
        available = live;
        if (before != after) level.setBlock(worldPosition, after, Block.UPDATE_CLIENTS);
        var color = channel();
        WirelessGrid.receive(this, color, tier, buffer, link, () -> !redstone.paused() && channel() == color);
    }

    private boolean setConnection(Direction side, boolean connect, Player player) {
        int bit = 1 << side.get3DDataValue();
        boolean enabled = (faces & bit) != 0;
        if (connect == enabled) return true;
        int count = Integer.bitCount(faces);
        if (enabled) {
            faces &= ~bit;
            if (count > 1) {
                var refund = extra.set(count - 2, ItemStack.EMPTY);
                if (!refund.isEmpty()) player.getInventory().placeItemBackInInventory(refund);
            }
        } else {
            int slot = spareSlot(player);
            switch (portAction(faces, side, slot >= 0)) {
                case MISSING_RECEIVER -> { return false; }
                case CONNECT_PAID -> {
                    var payment = player.getInventory().removeItem(slot, 1);
                    if (payment.isEmpty()) return false;
                    extra.set(count - 1, payment);
                }
            }
            faces |= bit;
        }
        setChanged();
        return true;
    }

    void dropLinks() { Containers.dropContents(level, worldPosition, extra); }

    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putLong("total_received", link.totalReceived);
        tag.putInt("faces", faces);
        ContainerHelper.saveAllItems(tag, extra, registries);
    }
    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        link.totalReceived = Math.max(0, tag.getLong("total_received"));
        faces = tag.getInt("faces") & 63;
        extra.clear();
        ContainerHelper.loadAllItems(tag, extra, registries);
    }
}
