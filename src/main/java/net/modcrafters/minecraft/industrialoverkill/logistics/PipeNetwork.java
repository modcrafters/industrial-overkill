package net.modcrafters.minecraft.industrialoverkill.logistics;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import zone.moddev.mc.lib.api.capabilities.IoMode;

/** Items and fluids advance in steps. Energy grids run once per level tick. */
final class PipeNetwork extends SavedData {
    private static final Direction[] SIDES = Direction.values();
    private static final Comparator<PipePort> PRIORITY = Comparator.comparingInt(PipePort::priority).reversed()
        .thenComparing(p -> p.address().pipe()).thenComparing(p -> p.address().side());
    private final Set<BlockPos> collars = new HashSet<>();
    private final List<Shipment> shipments = new ArrayList<>();
    final PipeEnergy energy = new PipeEnergy();
    private int nextId;

    static PipeNetwork in(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(new Factory<>(PipeNetwork::new, PipeNetwork::load),
            "industrial_overkill_pipe_shipments");
    }

    void offer(BlockPos pos) {
        collars.add(pos.immutable());
    }

    static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var network = in(level);
        network.energy.tick(level);
        long tick = level.getGameTime();
        if (tick % TransferModules.STEP == 0) network.advance(level);
        if (tick % TransferModules.INTERVAL == 0) network.dispatch(level);
    }

    /** A destination's different faces can share the same backing storage. Reserve across all of them. */
    private record Reservation(BlockPos target, boolean items) {
        Reservation(PipePort port) { this(port.address().target(), port.items()); }
    }

    /** Allow one new field per destination per pulse, accounting for the previous pulses still in transit. */
    private static final class Reservations {
        final Set<Reservation> claimed = new HashSet<>();
        final Map<Reservation, PipeCargo.Pending> incoming = new HashMap<>();

        void track(Shipment shipment) {
            var key = new Reservation(shipment.destination.target(), shipment.cargo.items());
            incoming.computeIfAbsent(key, ignored -> new PipeCargo.Pending()).add(shipment.cargo);
        }

        PipeCargo.Pending pending(PipePort port) {
            return incoming.get(new Reservation(port));
        }
    }

    void dispatch(ServerLevel level) {
        if (collars.isEmpty()) return;
        var candidates = new ArrayList<PipePort>();
        for (var pos : collars) {
            if (level.hasChunkAt(pos) && level.getBlockEntity(pos) instanceof CollarEntity collar)
                PipePort.collect(level, collar, candidates);
        }
        collars.clear();
        if (shipments.isEmpty() && candidates.stream().noneMatch(PipePort::active)) return;
        candidates.sort(PRIORITY);
        var reserved = new Reservations();
        var waiting = new LinkedHashMap<BlockPos, List<Shipment>>();
        for (var shipment : shipments) {
            if (shipment.destination != null)
                reserved.track(shipment);
            else waiting.computeIfAbsent(shipment.pos(), ignored -> new ArrayList<>()).add(shipment);
        }
        var used = new HashSet<PipePort.Module>();
        var byPipe = new HashMap<BlockPos, List<PipePort>>();
        for (var port : candidates) byPipe.computeIfAbsent(port.address().pipe(), ignored -> new ArrayList<>()).add(port);

        // A blocked shipment is already paid for. Search from its current pipe before extracting anything.
        var routes = new Routes(level, byPipe);
        for (var entry : waiting.entrySet()) {
            if (!level.hasChunkAt(entry.getKey())) continue;
            var paths = routes.from(entry.getKey());
            for (var shipment : entry.getValue()) {
                for (var port : paths.neighbors) {
                    // Reroute the whole package even if only part fits. Leftovers stop at the receiving collar.
                    // Passive storage in Both mode is not a request to return stranded cargo to its source.
                    if (!port.mode().canInsert() || (port.puller() == null && port.mode() == IoMode.BOTH)
                        || used.contains(port.puller()) || reserved.claimed.contains(new Reservation(port))
                        || shipment.cargo.space(level, port, reserved.pending(port)) <= 0) continue;
                    shipment.route(level, paths.to(port.address().pipe(), false), port, shipment.pos());
                    setDirty();
                    reserved.claimed.add(new Reservation(port));
                    if (port.puller() != null) used.add(port.puller());
                    break;
                }
            }
        }

        // One installed module gets at most one new batch per interval, even on a multi-face machine.
        for (var port : candidates) {
            if (port.puller() == null || !port.mode().canInsert() || reserved.claimed.contains(new Reservation(port))
                || used.contains(port.puller())) continue;
            var paths = routes.from(port.address().pipe());
            for (var source : paths.neighbors) {
                if (launch(level, source, port, paths, true, used, reserved)) break;
            }
        }
        for (var source : candidates) {
            if (source.pusher() == null || !source.mode().canExtract() || used.contains(source.pusher())) continue;
            var paths = routes.from(source.address().pipe());
            for (var target : paths.neighbors) {
                if (launch(level, source, target, paths, false, used, reserved)) break;
            }
        }
    }

    private boolean launch(ServerLevel level, PipePort source, PipePort target, Paths paths, boolean pulling,
                           Set<PipePort.Module> used, Reservations reserved) {
        if (source.items() != target.items() || source.address().target().equals(target.address().target())
            || !source.mode().canExtract() || !target.mode().canInsert()
            || used.contains(source.pusher()) || used.contains(target.puller())
            || reserved.claimed.contains(new Reservation(target))) return false;
        // A directional module provides intent even on Both. Avoid unfiltered two-way shuffling.
        if (source.mode() == IoMode.BOTH && target.mode() == IoMode.BOTH
            && (source.puller() != null || target.pusher() != null)
            && (source.puller() == null || !source.puller().filtered())
            && (target.pusher() == null || !target.pusher().filtered())
            && (source.pusher() == null || !source.pusher().filtered())
            && (target.puller() == null || !target.puller().filtered())) return false;
        var cargo = PipeCargo.extract(level, source, target, reserved.pending(target));
        if (cargo == null) return false;
        var shipment = new Shipment(++nextId, cargo);
        shipments.add(shipment);
        shipment.route(level, paths.to((pulling ? source : target).address().pipe(), pulling), target,
            source.address().target());
        if (source.pusher() != null) used.add(source.pusher());
        if (target.puller() != null) used.add(target.puller());
        reserved.claimed.add(new Reservation(target));
        setDirty();
        return true;
    }

    /** Cache loaded edges only for this dispatch. Chunk and block changes need no persistent invalidation. */
    private static final class Routes {
        final ServerLevel level;
        final Map<BlockPos, List<PipePort>> ports;
        final Map<BlockPos, List<BlockPos>> edges = new HashMap<>();
        BlockPos lastStart;
        Paths lastPaths;

        Routes(ServerLevel level, Map<BlockPos, List<PipePort>> ports) {
            this.level = level;
            this.ports = ports;
        }

        Paths from(BlockPos start) {
            if (!start.equals(lastStart)) {
                lastStart = start;
                lastPaths = new Paths(this, start);
            }
            return lastPaths;
        }

        List<BlockPos> adjacent(BlockPos pos) {
            var state = level.getBlockState(pos);
            if (!(state.getBlock() instanceof LogisticsPipeBlock)) return List.of();
            var neighbors = new ArrayList<BlockPos>(2);
            for (var side : SIDES) {
                if (LogisticsPipeBlock.connection(state, side) != LogisticsPipeBlock.Connection.PIPE) continue;
                if (LogisticsPipeBlock.linked(level, pos, side)) neighbors.add(pos.relative(side));
            }
            return neighbors;
        }
    }

    private static final class Paths {
        final Map<BlockPos, BlockPos> previous = new HashMap<>();
        final List<PipePort> neighbors = new ArrayList<>();

        Paths(Routes routes, BlockPos start) {
            var queue = new ArrayDeque<BlockPos>();
            previous.put(start, null);
            queue.add(start);
            while (!queue.isEmpty()) {
                var pos = queue.remove();
                neighbors.addAll(routes.ports.getOrDefault(pos, List.of()));
                for (var next : routes.edges.computeIfAbsent(pos, routes::adjacent)) {
                    if (previous.containsKey(next)) continue;
                    previous.put(next, pos);
                    queue.add(next);
                }
            }
            // Stable sort retains shortest paths at equal priority.
            neighbors.sort(Comparator.comparingInt(PipePort::priority).reversed());
        }

        Deque<BlockPos> to(BlockPos end, boolean reverse) {
            var path = new ArrayDeque<BlockPos>();
            for (var pos = end; pos != null; pos = previous.get(pos)) {
                if (reverse) path.addLast(pos);
                else path.addFirst(pos);
            }
            return path;
        }
    }

    void advance(ServerLevel level) {
        for (var it = shipments.iterator(); it.hasNext();) {
            var shipment = it.next();
            if (!level.hasChunkAt(shipment.pos())) continue;
            if (shipment.destination == null) {
                if (level.getGameTime() % TransferModules.INTERVAL == 0) shipment.show(level, shipment.pos());
                continue;
            }
            setDirty();
            var destination = PipePort.find(level, shipment.destination);
            if (destination == null || !destination.mode().canInsert() || destination.items() != shipment.cargo.items()) {
                shipment.stop(level);
                continue;
            }
            if (shipment.path.size() > 1) {
                var current = shipment.path.removeFirst();
                var delta = shipment.pos().subtract(current);
                var side = Direction.fromDelta(delta.getX(), delta.getY(), delta.getZ());
                if (side == null || !LogisticsPipeBlock.linked(level, current, side)) {
                    shipment.path.addFirst(current);
                    shipment.stop(level);
                    continue;
                }
                shipment.show(level, current);
            } else {
                // The last pipe owns a full step too, from its entry face through the destination collar.
                shipment.cargo.deliver(level, destination);
                if (shipment.cargo.empty()) it.remove();
                else shipment.stop(level);
            }
        }
    }

    void disconnected(ServerLevel level, BlockPos a, BlockPos b) {
        for (var shipment : shipments) {
            if (shipment.destination == null) continue;
            if (shipment.destination.pipe().equals(a) && shipment.destination.target().equals(b)) {
                shipment.stop(level);
                setDirty();
                continue;
            }
            BlockPos previous = null;
            for (var pos : shipment.path) {
                if (a.equals(previous) && b.equals(pos) || b.equals(previous) && a.equals(pos)) {
                    shipment.stop(level);
                    setDirty();
                    break;
                }
                previous = pos;
            }
        }
    }

    void broken(ServerLevel level, BlockPos pos) {
        for (var it = shipments.iterator(); it.hasNext();) {
            var shipment = it.next();
            if (shipment.pos().equals(pos)) {
                it.remove();
                PipeMotion.clear(level, shipment.id, pos);
                shipment.cargo.drop(level, pos);
                setDirty();
            } else if (shipment.path.contains(pos)) {
                shipment.stop(level);
                setDirty();
            }
        }
    }

    private static final class Shipment {
        final int id;
        final PipeCargo cargo;
        Deque<BlockPos> path = new ArrayDeque<>();
        PipePort.Address destination;

        Shipment(int id, PipeCargo cargo) { this.id = id; this.cargo = cargo; }
        BlockPos pos() { return path.getFirst(); }

        void route(ServerLevel level, Deque<BlockPos> path, PipePort port, BlockPos from) {
            this.path = path;
            destination = port.address();
            show(level, from);
        }

        void stop(ServerLevel level) {
            destination = null;
            while (path.size() > 1) path.removeLast();
            show(level, pos());
        }

        void show(ServerLevel level, BlockPos from) {
            var iter = path.iterator();
            var pipe = iter.next();
            boolean last = !iter.hasNext();
            var to = last ? (destination == null ? pipe : destination.target()) : iter.next();
            PipeMotion.send(level, id, cargo, from, pipe, to, last);
        }
    }

    record StuckCargo(int id, ItemStack stack, FluidStack fluid) {}

    /** Keep shipment order, pooling identical fluid batches so a bucket can take four basic fields. */
    int stuckCargo(BlockPos node, StuckCargo[] visible) {
        java.util.Arrays.fill(visible, null);
        var tanks = new ArrayList<FluidStack>();
        int count = 0;
        for (var shipment : shipments) {
            if (shipment.destination != null || !node.equals(shipment.pos())) continue;
            var fluid = shipment.cargo.fluid();
            if (!fluid.isEmpty()) {
                var existing = tanks.stream().filter(t -> FluidStack.isSameFluidSameComponents(t, fluid)).findFirst();
                if (existing.isPresent()) {
                    var tank = existing.get();
                    tank.grow(Math.min(fluid.getAmount(), Integer.MAX_VALUE - tank.getAmount()));
                    continue;
                }
                tanks.add(fluid.copy());
            }
            if (count < visible.length) visible[count] = new StuckCargo(shipment.id, shipment.cargo.item().copy(),
                fluid.isEmpty() ? FluidStack.EMPTY : tanks.getLast());
            count++;
        }
        return Math.max(0, count - visible.length);
    }

    ItemStack fillContainer(ServerLevel level, BlockPos node, StuckCargo shown, ItemStack cursor) {
        if (shown == null || shown.fluid().isEmpty() || cursor.isEmpty()) return ItemStack.EMPTY;
        var handler = FluidUtil.getFluidHandler(cursor.copyWithCount(1)).orElse(null);
        if (handler == null) return ItemStack.EMPTY;
        long available = 0;
        for (var shipment : shipments) {
            if (!matchesTank(shipment, shown.fluid(), node)) continue;
            if (available == 0 && shipment.id != shown.id()) return ItemStack.EMPTY;
            available += shipment.cargo.fluid().getAmount();
        }
        if (available == 0) return ItemStack.EMPTY;
        int offered = (int) Math.min(available, shown.fluid().getAmount());
        int remaining = handler.fill(shown.fluid().copyWithAmount(offered), IFluidHandler.FluidAction.EXECUTE);
        var result = handler.getContainer();
        if (remaining <= 0 || remaining > offered || result.isEmpty()) return ItemStack.EMPTY;
        for (var it = shipments.iterator(); remaining > 0 && it.hasNext();) {
            var shipment = it.next();
            if (!matchesTank(shipment, shown.fluid(), node)) continue;
            var fluid = shipment.cargo.fluid();
            int amount = Math.min(remaining, fluid.getAmount());
            fluid.shrink(amount);
            remaining -= amount;
            if (fluid.isEmpty()) {
                it.remove();
                PipeMotion.clear(level, shipment.id, shipment.pos());
            }
        }
        setDirty();
        return result;
    }

    private static boolean matchesTank(Shipment shipment, FluidStack fluid, BlockPos node) {
        return shipment.destination == null && node.equals(shipment.pos())
            && FluidStack.isSameFluidSameComponents(shipment.cargo.fluid(), fluid);
    }

    /** Recheck the exact shipment on the server. A stale slot must never claim its replacement. */
    boolean canTake(BlockPos node, StuckCargo shown) {
        if (shown == null || shown.stack().isEmpty()) return false;
        for (var shipment : shipments) {
            if (shipment.id == shown.id())
                return shipment.destination == null && ItemStack.matches(shipment.cargo.item(), shown.stack())
                    && shipment.pos().equals(node);
        }
        return false;
    }

    void taken(ServerLevel level, BlockPos node, StuckCargo shown, int remaining) {
        for (var it = shipments.iterator(); it.hasNext();) {
            var shipment = it.next();
            if (shipment.id != shown.id()) continue;
            if (shipment.destination != null || !node.equals(shipment.pos()) || !ItemStack.matches(shipment.cargo.item(), shown.stack())
                || remaining >= shown.stack().getCount()) return;
            if (remaining <= 0) {
                it.remove();
                PipeMotion.clear(level, shipment.id, shipment.pos());
            } else shipment.cargo.item().setCount(remaining);
            setDirty();
            return;
        }
    }

    int shipmentCount() { return shipments.size(); }

    record Traffic(int moving, long stuckItems, long stuckFluid) {}

    /** Read-only HUD summary. Never copy stacks or inspect neighboring inventories. */
    Traffic traffic(BlockPos node) {
        int moving = 0;
        long items = 0, fluid = 0;
        for (var shipment : shipments) {
            if (!node.equals(shipment.pos())) continue;
            if (shipment.destination != null) moving++;
            else if (shipment.cargo.items()) items += shipment.cargo.item().getCount();
            else fluid += shipment.cargo.fluid().getAmount();
        }
        return new Traffic(moving, items, fluid);
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        var list = new ListTag();
        for (var shipment : shipments) {
            var entry = shipment.cargo.save(registries);
            entry.putLongArray("path", shipment.path.stream().mapToLong(BlockPos::asLong).toArray());
            if (shipment.destination != null) {
                entry.putString("side", shipment.destination.side().getSerializedName());
                entry.putString("group", shipment.destination.group());
            }
            list.add(entry);
        }
        tag.put("shipments", list);
        return tag;
    }

    static PipeNetwork load(CompoundTag tag, HolderLookup.Provider registries) {
        var network = new PipeNetwork();
        for (var value : tag.getList("shipments", Tag.TAG_COMPOUND)) {
            var entry = (CompoundTag) value;
            var shipment = new Shipment(++network.nextId, PipeCargo.load(entry, registries));
            for (long pos : entry.getLongArray("path")) shipment.path.add(BlockPos.of(pos));
            if (shipment.path.isEmpty() || shipment.cargo.empty()) continue;
            var side = Direction.byName(entry.getString("side"));
            if (side != null)
                shipment.destination = new PipePort.Address(shipment.path.getLast(), side, entry.getString("group"));
            network.shipments.add(shipment);
        }
        return network;
    }
}
