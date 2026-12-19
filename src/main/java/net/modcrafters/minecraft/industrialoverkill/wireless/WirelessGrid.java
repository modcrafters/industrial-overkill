package net.modcrafters.minecraft.industrialoverkill.wireless;

import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntUnaryOperator;

import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.energy.IEnergyStorage;
import zone.moddev.mc.lib.api.automation.LinkedWirelessGrid;

/** Industrial Overkill supplies channel identity, tier bounds and overlay telemetry. */
final class WirelessGrid {
    private WirelessGrid() {}

    private record Channel(DyeColor colour) {}

    static void emit(BlockEntity host, DyeColor colour, WirelessTier tier, IntUnaryOperator extract, IntConsumer refund, BooleanSupplier valid) {
        LinkedWirelessGrid.emit(host, new Channel(colour), tier.rate, tier.range,
            WirelessPower.workBounds(host.getBlockPos(), tier.range), receivers -> {
                if (host instanceof TransmitterState.Source source) source.transmitter().updateReceivers(receivers);
            }, extract, refund, valid);
    }

    static void receive(BlockEntity host, DyeColor colour, WirelessTier tier, IEnergyStorage storage,
                        LinkedWirelessGrid.Link link, BooleanSupplier valid) {
        LinkedWirelessGrid.receive(host, new Channel(colour), tier.rate, storage, link, valid);
    }
}
