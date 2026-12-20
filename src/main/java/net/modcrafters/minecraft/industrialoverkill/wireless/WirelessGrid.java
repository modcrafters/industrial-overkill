package net.modcrafters.minecraft.industrialoverkill.wireless;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import java.util.stream.Collectors;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.energy.IEnergyStorage;
import zone.moddev.mc.lib.api.automation.AreaEffect;
import zone.moddev.mc.lib.api.capabilities.EnergyBuffer;

/** Each receiver prefers its previous in-range transmitter on the same channel. */
final class WirelessGrid {
    private static final AreaEffect<DyeColor, Supply> POWER = new AreaEffect<>();

    private WirelessGrid() {}

    static final class Link {
        BlockPos source;
        int received;
        long totalReceived;
    }

    private record Supply(int rate, EnergyBuffer buffer, LongConsumer overflow, IntConsumer sent, List<Sink> targets) {}
    private record Sink(BlockPos pos, int rate, IEnergyStorage storage, Link link, BooleanSupplier active) {}

    static void emit(BlockEntity host, DyeColor colour, WirelessTier tier, EnergyBuffer buffer,
                     LongConsumer overflow, IntConsumer sent, BooleanSupplier valid) {
        POWER.source(host, colour, WirelessPower.workBounds(host.getBlockPos(), tier.range),
            new Supply(tier.rate, buffer, overflow, sent, new ArrayList<>()), valid, WirelessGrid::dispatch);
    }

    static void receive(BlockEntity host, DyeColor colour, WirelessTier tier, IEnergyStorage storage,
                        Link link, BooleanSupplier valid) {
        var previous = link.source;
        link.source = null;
        link.received = 0;
        POWER.target(host, colour, valid, (sources, active) -> {
            var source = select(host, previous, sources);
            if (source == null) return;
            link.source = source.host().getBlockPos();
            source.value().targets.add(new Sink(host.getBlockPos(), tier.rate, storage, link, active));
        });
    }

    private static AreaEffect.Source<Supply> select(BlockEntity host, BlockPos previous, List<AreaEffect.Source<Supply>> sources) {
        AreaEffect.Source<Supply> nearest = null;
        double best = Double.POSITIVE_INFINITY;
        for (var source : sources) {
            if (source.host() == host) continue;
            var pos = source.host().getBlockPos();
            if (pos.equals(previous)) return source;
            double distance = host.getBlockPos().distSqr(pos);
            if (distance < best || distance == best && (nearest == null || pos.compareTo(nearest.host().getBlockPos()) < 0)) {
                nearest = source;
                best = distance;
            }
        }
        return nearest;
    }

    private static void dispatch(AreaEffect.Source<Supply> source) {
        var supply = source.value();
        if (source.host() instanceof TransmitterState.Source transmitter) {
            transmitter.transmitter().updateReceivers(supply.targets.stream().map(Sink::pos).collect(Collectors.toUnmodifiableSet()));
        }
        int size = supply.targets.size();
        int budget = supply.rate;
        long tick = source.host().getLevel().getGameTime();
        for (int i = 0; i < size && budget > 0; i++) {
            var sink = supply.targets.get(Math.floorMod(tick + i, size));
            int delivered = deliver(supply.buffer, sink.storage, Math.min(budget, sink.rate), supply.overflow,
                () -> source.active().getAsBoolean() && sink.active.getAsBoolean());
            sink.link.received = delivered;
            sink.link.totalReceived += delivered;
            if (delivered > 0) supply.sent.accept(delivered);
            budget -= delivered;
        }
    }

    /** Extraction can synchronously disconnect a radio or refill either buffer. */
    static int deliver(EnergyBuffer source, IEnergyStorage receiver, int limit, LongConsumer overflow, BooleanSupplier active) {
        if (source == receiver || limit <= 0 || !active.getAsBoolean()) return 0;
        int space = Math.min(limit, receiver.receiveEnergy(limit, true));
        if (space <= 0 || !active.getAsBoolean()) return 0;
        int sent = source.extractEnergy(space, false);
        if (sent <= 0) return 0;
        int delivered = active.getAsBoolean() ? Math.clamp(receiver.receiveEnergy(sent, false), 0, sent) : 0;
        if (delivered < sent) {
            int rejected = sent - delivered;
            long pending = rejected - source.refundExtraction(rejected);
            if (pending > 0) overflow.accept(pending);
        }
        return delivered;
    }
}
