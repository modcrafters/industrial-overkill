package net.modcrafters.minecraft.industrialoverkill.logistics;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.BlockCapabilityCache;
import net.neoforged.neoforge.energy.IEnergyStorage;
import zone.moddev.mc.lib.api.capabilities.IoMode;

/** Loaded upgrades only. Rebuild connectivity on edits, never walk transit pipes in the steady-state tick. */
final class PipeEnergy {
    private static final Direction[] SIDES = Direction.values();
    private final Map<BlockPos, CollarEntity> nodes = new HashMap<>();
    private final Set<Grid> grids = new HashSet<>();
    private final Map<BlockPos, Grid> membership = new HashMap<>();
    private final Set<BlockPos> changed = new HashSet<>();

    void add(CollarEntity node) {
        nodes.put(node.getBlockPos(), node);
        invalidate(node.getBlockPos());
    }

    void remove(CollarEntity node) {
        if (nodes.remove(node.getBlockPos(), node)) invalidate(node.getBlockPos());
    }

    void invalidate(BlockPos pos) { changed.add(pos.immutable()); }

    void tick(ServerLevel level) {
        if (!changed.isEmpty()) rebuild(level);
        for (var grid : grids) {
            if (!changed.isEmpty()) break;
            grid.tick(level);
        }
    }

    private void rebuild(ServerLevel level) {
        // A new bridge can merge adjacent grids. A removed one can split its previous grid.
        var affected = new HashSet<Grid>();
        var remaining = new HashSet<BlockPos>();
        for (var pos : changed) {
            if (nodes.containsKey(pos)) remaining.add(pos);
            affected.add(membership.get(pos));
            for (var side : SIDES) affected.add(membership.get(pos.relative(side)));
        }
        changed.clear();
        affected.remove(null);
        for (var old : affected) {
            grids.remove(old);
            for (var node : old.nodes) {
                var pos = node.getBlockPos();
                membership.remove(pos);
                if (nodes.containsKey(pos)) remaining.add(pos);
            }
        }
        var queue = new ArrayDeque<CollarEntity>();
        for (var origin : new ArrayList<>(remaining)) {
            if (!remaining.remove(origin)) continue;
            var start = nodes.get(origin);
            var grid = new Grid();
            grids.add(grid);
            queue.add(start);
            while (!queue.isEmpty()) {
                var node = queue.remove();
                var pos = node.getBlockPos();
                membership.put(pos, grid);
                grid.nodes.add(node);
                grid.rate = Math.min(grid.rate, node.tier().rate);
                for (var side : SIDES) {
                    var connection = LogisticsPipeBlock.connection(node.getBlockState(), side);
                    if (connection.endpoint()) {
                        var target = pos.relative(side);
                        grid.faces.add(new Face(node, side, target, BlockCapabilityCache.create(
                            Capabilities.EnergyStorage.BLOCK, level, target, side.getOpposite())));
                    }
                    if (connection != LogisticsPipeBlock.Connection.PIPE) continue;
                    var next = pos.relative(side);
                    if (remaining.contains(next) && LogisticsPipeBlock.linked(level, pos, side)) {
                        remaining.remove(next);
                        queue.add(nodes.get(next));
                    }
                }
            }
            grid.faces.sort(Comparator.comparingInt(Face::priority).reversed());
            // An endpoint that accepted less than simulated can leave a small balance across a split or reload.
            for (var node : grid.nodes) {
                if (node == start || node.pendingEnergy() == 0) continue;
                start.pendingEnergy(start.pendingEnergy() + node.pendingEnergy());
                node.pendingEnergy(0);
            }
        }
    }

    private record Face(CollarEntity node, Direction side, BlockPos target,
                        BlockCapabilityCache<IEnergyStorage, Direction> capability) {
        int priority() { return node.priority(side); }

        void sample(ServerLevel level, Grid grid) {
            if (!level.hasChunkAt(target) || !level.shouldTickBlocksAt(target) || grid.seen.contains(target)) return;
            var storage = capability.getCapability();
            if (storage == null) return;
            var mode = node.energyMode(side);
            if (mode == IoMode.DISABLED) return;
            boolean out = mode.canExtract() && storage.canExtract();
            boolean in = mode.canInsert() && storage.canReceive();
            int supply = out ? storage.extractEnergy(grid.rate, true) : 0;
            int demand = in ? storage.receiveEnergy(grid.rate, true) : 0;
            if (supply <= 0 && demand <= 0) return;
            grid.seen.add(target);
            var port = new Port(storage, priority(), supply, demand);
            if (out && in) grid.buffers.add(port);
            else if (out) grid.sources.add(port);
            else grid.sinks.add(port);
        }
    }

    static final class Port {
        final IEnergyStorage storage;
        final int priority, supply, demand;
        int share;

        Port(IEnergyStorage storage, int priority, int supply, int demand) {
            this.storage = storage;
            this.priority = priority;
            this.supply = supply;
            this.demand = demand;
        }
    }

    private static final class Grid {
        final List<CollarEntity> nodes = new ArrayList<>();
        final List<Face> faces = new ArrayList<>();
        final Set<BlockPos> seen = new HashSet<>();
        final List<Port> sources = new ArrayList<>(), sinks = new ArrayList<>(), buffers = new ArrayList<>();
        int rate = Integer.MAX_VALUE;
        Boolean lit;

        void tick(ServerLevel level) {
            sources.clear();
            sinks.clear();
            buffers.clear();
            seen.clear();
            for (var face : faces) face.sample(level, this);
            var anchor = nodes.getFirst();
            int balance = anchor.pendingEnergy();
            // A bidirectional battery gets one role per tick. Never circulate power between batteries.
            boolean discharge = sources.isEmpty() && !sinks.isEmpty() && balance == 0;
            for (var port : buffers) {
                if (discharge && port.supply > 0) sources.add(port);
                else if (!discharge && port.demand > 0) sinks.add(port);
            }
            boolean powered = balance > 0 || !sources.isEmpty();
            if (lit == null || lit != powered) {
                lit = powered;
                for (var node : nodes) node.powered(powered);
            }
            if (!powered || sinks.isEmpty()) return;
            anchor.pendingEnergy(transfer(sources, sinks, rate, balance, level.getGameTime()));
        }
    }

    private static final Comparator<Port> PRIORITY = Comparator.comparingInt((Port p) -> p.priority).reversed();

    static int transfer(List<Port> sources, List<Port> sinks, int rate, int balance, long tick) {
        int demand = 0;
        for (var sink : sinks) demand = Math.min(rate, demand + sink.demand);
        int available = balance;
        if (demand > balance) available += distribute(sources, demand - balance, true, tick);
        return available - distribute(sinks, Math.min(rate, available), false, tick);
    }

    /** Water-fill each priority band. Redistribute capped shares before executing once per handler. */
    private static int distribute(List<Port> ports, int budget, boolean extract, long tick) {
        ports.sort(PRIORITY);
        int moved = 0;
        for (int start = 0; start < ports.size() && moved < budget;) {
            int end = start + 1;
            while (end < ports.size() && ports.get(end).priority == ports.get(start).priority) end++;
            int size = end - start;
            int offset = Math.floorMod(tick, size);
            int left = budget - moved;
            int active = size;
            for (int i = start; i < end; i++) ports.get(i).share = 0;
            while (left > 0 && active > 0) {
                // Resolve caps before assigning indivisible FE, or the same peer can win two remainders.
                int portion = Math.max(1, left / active);
                active = 0;
                for (int i = 0; i < size && left > 0; i++) {
                    var port = ports.get(start + (i + offset) % size);
                    int limit = extract ? port.supply : port.demand;
                    if (port.share >= limit) continue;
                    int grant = Math.min(limit - port.share, portion);
                    port.share += grant;
                    left -= grant;
                    if (port.share < limit) active++;
                }
            }
            for (int i = start; i < end; i++) {
                var port = ports.get(i);
                if (port.share > 0) moved += extract ? port.storage.extractEnergy(port.share, false)
                    : port.storage.receiveEnergy(port.share, false);
            }
            start = end;
        }
        return moved;
    }
}
