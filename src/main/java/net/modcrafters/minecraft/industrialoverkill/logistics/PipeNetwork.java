package net.modcrafters.minecraft.industrialoverkill.logistics;

import zone.moddev.mc.lib.machine.neoforge.MachinePorts;
import zone.moddev.mc.lib.api.automation.ResourceNetwork;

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
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import zone.moddev.mc.lib.api.automation.ResourceGroup;
import zone.moddev.mc.lib.api.capabilities.IoMode;

/** Registered cargo advances in steps. Energy grids run once per level tick. */
final class PipeNetwork extends SavedData {
    private static final Direction[] SIDES = Direction.values();
    private static final Comparator<PipePort> PRIORITY = Comparator.comparingInt(PipePort::priority).reversed()
        .thenComparing(p -> p.address().pipe()).thenComparing(p -> p.address().side());
    private final Set<BlockPos> collars = new HashSet<>();
    private final List<Shipment> shipments = new ArrayList<>();
    // Preserve unavailable mod payloads verbatim until the provider returns on a later load.
    private final List<CompoundTag> unresolved = new ArrayList<>();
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
        if (tick % PipeModule.STEP == 0) network.advance(level);
        if (tick % PipeModule.INTERVAL == 0) network.dispatch(level);
    }

    private static BlockPos storagePosition(ServerLevel level, BlockPos pos) {
        var access = MachinePorts.at(level, pos);
        return access == null ? pos : access.owner().getBlockPos();
    }

    /** A destination's different faces can share the same backing storage. Reserve across all of them. */
    private record Reservation(BlockPos target, PipeResource<?, ?> resource) {
        Reservation(PipePort port) { this(port.storagePosition(), port.resource()); }
    }

    /** Allow one new field per destination per pulse, accounting for the previous pulses still in transit. */
    private static final class Reservations {
        final Set<Reservation> claimed = new HashSet<>();
        // If a specific route succeeded, leave more of that type for it on the next pulse.
        final Map<ResourceGroup<?>, Set<Object>> preferred = new HashMap<>();
        final Map<Reservation, PipeCargo.Pending> incoming = new HashMap<>();

        void track(ServerLevel level, Shipment shipment) {
            var key = new Reservation(storagePosition(level, shipment.destination.target()), shipment.cargo.resource());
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
                reserved.track(level, shipment);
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
                    if (port.inputChannel() != shipment.channel || !port.mode().canInsert()
                        || (port.puller() == null && port.mode() == IoMode.BOTH)
                        || used.contains(port.puller()) || reserved.claimed.contains(new Reservation(port))
                        || port.buffered() && reserved.pending(port) != null
                        || shipment.cargo.space(level, port, reserved.pending(port)) <= 0) continue;
                    shipment.route(level, paths.to(port.address().pipe(), false), port, shipment.pos());
                    setDirty();
                    reserved.claimed.add(new Reservation(port));
                    if (port.puller() != null) used.add(port.puller());
                    break;
                }
            }
        }

        // Try specific routes across both initiating directions before a general puller can claim the cargo.
        if (candidates.stream().anyMatch(PipePort::filteredOutput))
            dispatchModules(level, candidates, routes, used, reserved, RouteOrder.FILTERED_PUSH);
        if (candidates.stream().anyMatch(PipePort::filteredInput))
            dispatchModules(level, candidates, routes, used, reserved, RouteOrder.FILTERED_PULL);
        dispatchModules(level, candidates, routes, used, reserved, RouteOrder.GENERAL);
    }

    private enum RouteOrder {
        FILTERED_PUSH, FILTERED_PULL, GENERAL;

        static RouteOrder of(PipePort from, PipePort to) {
            if (from.filteredOutput()) return FILTERED_PUSH;
            return to.filteredInput() ? FILTERED_PULL : GENERAL;
        }
    }

    private void dispatchModules(ServerLevel level, List<PipePort> candidates, Routes routes,
                                 Set<PipePort.Module> used, Reservations reserved, RouteOrder order) {
        // One installed module gets at most one new batch per interval, even on a multi-face machine.
        for (var port : candidates) {
            if (port.machine() || order == RouteOrder.FILTERED_PUSH || port.puller() == null
                || port.filteredInput() != (order == RouteOrder.FILTERED_PULL)
                || !port.mode().canInsert() || reserved.claimed.contains(new Reservation(port))
                || used.contains(port.puller())) continue;
            var paths = routes.from(port.address().pipe());
            for (var source : paths.neighbors) {
                if (RouteOrder.of(source, port) == order
                    && launch(level, source, port, paths, true, used, reserved)) break;
            }
        }
        for (var source : candidates) {
            // Machine pullers only request from passive sources. Their active sender must launch here.
            if (source.machine() || source.pusher() == null
                || source.filteredOutput() != (order == RouteOrder.FILTERED_PUSH)
                || !source.mode().canExtract() || used.contains(source.pusher())) continue;
            var paths = routes.from(source.address().pipe());
            for (var target : paths.neighbors) {
                if (order == RouteOrder.FILTERED_PULL && !target.machine()) continue;
                if (RouteOrder.of(source, target) == order
                    && launch(level, source, target, paths, false, used, reserved)) break;
            }
        }
    }

    // A matched pusher and puller explicitly request this direction, even on mixed chests.
    // Keep passive Both connections from shuffling unfiltered cargo back and forth.
    private static boolean wouldBounce(PipePort source, PipePort target) {
        return (source.pusher() == null || target.puller() == null)
            && source.mode() == IoMode.BOTH && target.mode() == IoMode.BOTH
            && (source.puller() != null || target.pusher() != null)
            && !source.filteredInput() && !target.filteredOutput()
            && !source.filteredOutput() && !target.filteredInput();
    }

    private boolean launch(ServerLevel level, PipePort source, PipePort target, Paths paths, boolean pulling,
                           Set<PipePort.Module> used, Reservations reserved) {
        return launch(level, source, target, paths, pulling, used, reserved, Integer.MAX_VALUE);
    }

    private boolean launch(ServerLevel level, PipePort source, PipePort target, Paths paths, boolean pulling,
                           Set<PipePort.Module> used, Reservations reserved, int limit) {
        if (target.buffered() && reserved.pending(target) != null) return false;
        if (source.machine() && source.pusher() != null) return false;
        if (source.resource() != target.resource() || source.outputChannel() != target.inputChannel()
            || source.storagePosition().equals(target.storagePosition())
            || !source.mode().canExtract() || !target.mode().canInsert()
            || used.contains(source.pusher()) || used.contains(target.puller())
            || reserved.claimed.contains(new Reservation(target))) return false;
        if (wouldBounce(source, target)) return false;
        boolean specific = source.filteredOutput() || target.filteredInput();
        var cargo = PipeCargo.extract(level, source, target, reserved.pending(target),
            source.filteredOutput() ? Set.of() : reserved.preferred.getOrDefault(source.group(), Set.of()),
            Math.min(limit, Math.min(source.pusher() == null ? Integer.MAX_VALUE : source.pusher().batch(),
                target.puller() == null ? Integer.MAX_VALUE : target.puller().batch())));
        if (cargo == null) return false;
        if (specific) reserved.preferred.computeIfAbsent(source.group(), ignored -> new HashSet<>())
            .add(cargo.key());
        var shipment = new Shipment(++nextId, cargo);
        shipment.channel = source.outputChannel();
        shipments.add(shipment);
        shipment.route(level, paths.to((pulling ? source : target).address().pipe(), pulling), target,
            source.address().target());
        if (source.pusher() != null) used.add(source.pusher());
        if (target.puller() != null) used.add(target.puller());
        reserved.claimed.add(new Reservation(target));
        setDirty();
        return true;
    }

    // Calls from standard sided capabilities run between network pulses. Walk only loaded,
    // connected pipes and include every unconsumed reservation, including receiving buffers.
    private boolean routing;

    private Paths endpoints(ServerLevel level, BlockPos start) {
        return new Routes(level, null).from(start);
    }

    private Reservations outstanding(ServerLevel level) {
        var reserved = new Reservations();
        for (var shipment : shipments)
            if (shipment.destination != null) reserved.track(level, shipment);
        return reserved;
    }

    int insert(ServerLevel level, BlockPos pipe, Direction side, PipeCargo<?, ?> offered,
               DyeColor channel, PipePort sender, boolean simulate) {
        if (routing || offered.empty()) return 0;
        routing = true;
        try {
            var paths = endpoints(level, pipe);
            // These paths belong to this insertion. Preserve priority and distance within each dispatch pass.
            if (sender != null)
                paths.neighbors.sort(Comparator.comparing(target -> RouteOrder.of(sender, target)));
            var reserved = outstanding(level);
            var source = pipe.relative(side);
            var owner = storagePosition(level, source);
            for (var target : paths.neighbors) {
                if (target.storagePosition().equals(owner) || target.inputChannel() != channel
                    || target.resource() != offered.resource()) continue;
                if (sender != null && wouldBounce(sender, target)) continue;
                var pending = reserved.pending(target);
                if (target.buffered() && pending != null) continue;
                int count = offered.space(level, target, pending);
                if (target.puller() != null) count = Math.min(count, target.puller().batch());
                if (count <= 0) continue;
                if (!simulate) {
                    var cargo = offered.copy();
                    cargo.remaining(count);
                    var shipment = new Shipment(++nextId, cargo);
                    shipment.channel = channel;
                    shipments.add(shipment);
                    shipment.route(level, paths.to(target.address().pipe(), false), target, source);
                    setDirty();
                }
                return count;
            }
            return 0;
        } finally {
            routing = false;
        }
    }

    boolean request(ServerLevel level, PipePort target, int max) {
        if (routing || !target.buffered() || max <= 0) return false;
        routing = true;
        try {
            var reserved = outstanding(level);
            // Capacity is shared across faces, but only the addressed puller should wait here.
            if (reserved.pending(target) != null)
                return shipments.stream().anyMatch(shipment -> shipment.matches(level, target));
            var paths = endpoints(level, target.address().pipe());
            for (var source : paths.neighbors) {
                // An active sender already has its own schedule and must not be run a second time.
                if (source.pusher() != null) continue;
                if (launch(level, source, target, paths, true, new HashSet<>(), reserved, max)) return true;
            }
            return false;
        } finally {
            routing = false;
        }
    }

    PipeCargo<?, ?> receive(ServerLevel level, PipePort target, int limit, boolean simulate) {
        if (limit <= 0 || !target.buffered()) return null;
        for (var it = shipments.iterator(); it.hasNext();) {
            var shipment = it.next();
            if (!shipment.arrived || !shipment.matches(level, target)) continue;
            var result = shipment.cargo.copy();
            result.remaining(Math.min(result.amount(), limit));
            if (!simulate) {
                shipment.cargo.remaining(shipment.cargo.amount() - result.amount());
                if (shipment.cargo.empty()) it.remove();
                setDirty();
            }
            return result;
        }
        return null;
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
        final Map<BlockPos, BlockPos> previous;
        final List<PipePort> neighbors = new ArrayList<>();

        Paths(Routes routes, BlockPos start) {
            var graph = new ResourceNetwork<BlockPos>(routes.level::hasChunkAt,
                pos -> routes.edges.computeIfAbsent(pos, routes::adjacent));
            previous = graph.routes(start);
            for (var pos : previous.keySet()) {
                if (routes.ports != null) neighbors.addAll(routes.ports.getOrDefault(pos, List.of()));
                else if (routes.level.getBlockEntity(pos) instanceof CollarEntity collar)
                    PipePort.collect(routes.level, collar, neighbors, false);
            }
            // Stable sort retains shortest paths at equal priority.
            neighbors.sort(Comparator.comparingInt(PipePort::priority).reversed());
        }

        Deque<BlockPos> to(BlockPos end, boolean reverse) {
            var path = new ArrayDeque<BlockPos>();
            for (var pos = end; pos != null; pos = previous.get(pos)) {
                if (reverse) path.addLast(pos);
                else path.addFirst(pos);
                if (pos.equals(previous.get(pos))) break;
            }
            return path;
        }
    }

    void advance(ServerLevel level) {
        for (var it = shipments.iterator(); it.hasNext();) {
            var shipment = it.next();
            if (!level.hasChunkAt(shipment.pos())) continue;
            if (shipment.destination == null) {
                if (level.getGameTime() % PipeModule.INTERVAL == 0) shipment.show(level, shipment.pos());
                continue;
            }
            setDirty();
            var destination = PipePort.find(level, shipment.destination, shipment.channel, shipment.cargo);
            if (destination == null || !destination.mode().canInsert() || destination.resource() != shipment.cargo.resource()) {
                shipment.stop(level);
                continue;
            }
            if (shipment.arrived) {
                if (!destination.buffered()) shipment.stop(level);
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
                if (destination.buffered()) {
                    shipment.arrived = true;
                    PipeMotion.clear(level, shipment.id, shipment.pos());
                    continue;
                }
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
                shipment.cargo.drop(level, pos);
                it.remove();
                PipeMotion.clear(level, shipment.id, pos);
                setDirty();
            } else if (shipment.path.contains(pos)) {
                shipment.stop(level);
                setDirty();
            }
        }
    }

    private static final class Shipment {
        final int id;
        final PipeCargo<?, ?> cargo;
        Deque<BlockPos> path = new ArrayDeque<>();
        PipePort.Address destination;
        DyeColor channel = DyeColor.BLACK;
        boolean arrived;

        Shipment(int id, PipeCargo<?, ?> cargo) { this.id = id; this.cargo = cargo; }

        boolean matches(ServerLevel level, PipePort target) {
            return target.address().equals(destination) && channel == target.inputChannel() && cargo.accepted(level, target);
        }
        BlockPos pos() { return path.getFirst(); }

        void route(ServerLevel level, Deque<BlockPos> path, PipePort port, BlockPos from) {
            this.path = path;
            destination = port.address();
            show(level, from);
        }

        void stop(ServerLevel level) {
            arrived = false;
            destination = null;
            while (path.size() > 1) path.removeLast();
            show(level, pos());
        }

        void show(ServerLevel level, BlockPos from) {
            var iter = path.iterator();
            var pipe = iter.next();
            boolean last = !iter.hasNext();
            var to = last ? (destination == null ? pipe : destination.target()) : iter.next();
            PipeMotion.send(level, id, cargo, channel, from, pipe, to, last);
        }
    }

    record StuckCargo(int id, ItemStack stack, FluidStack fluid, PipeCargo<?, ?> snapshot) {
        boolean represents(PipeCargo<?, ?> cargo) {
            return snapshot != null && snapshot.amount() == cargo.amount() && snapshot.matches(cargo);
        }
    }

    /** Keep shipment order, pooling identical fluid batches so a bucket can take four basic fields. */
    int stuckCargo(ServerLevel level, BlockPos node, StuckCargo[] visible) {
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
            if (count < visible.length) {
                visible[count] = fluid.isEmpty()
                    ? new StuckCargo(shipment.id, shipment.cargo.recovery(level.registryAccess()), FluidStack.EMPTY, shipment.cargo.copy())
                    : new StuckCargo(shipment.id, ItemStack.EMPTY, tanks.getLast(), null);
            }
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
                return shipment.destination == null && shown.represents(shipment.cargo)
                    && shipment.pos().equals(node);
        }
        return false;
    }

    void taken(ServerLevel level, BlockPos node, StuckCargo shown, int remaining) {
        for (var it = shipments.iterator(); it.hasNext();) {
            var shipment = it.next();
            if (shipment.id != shown.id()) continue;
            if (shipment.destination != null || !node.equals(shipment.pos()) || !shown.represents(shipment.cargo)
                || remaining >= shown.stack().getCount()) return;
            if (remaining <= 0) {
                it.remove();
                PipeMotion.clear(level, shipment.id, shipment.pos());
            } else shipment.cargo.remaining(remaining);
            setDirty();
            return;
        }
    }

    int shipmentCount() { return shipments.size(); }

    record Traffic(int moving, long stuckItems, long stuckFluid, int otherFields) {}

    /** Read-only HUD summary. Never copy stacks or inspect neighboring inventories. */
    Traffic traffic(BlockPos node) {
        int moving = 0, other = 0;
        long items = 0, fluid = 0;
        for (var shipment : shipments) {
            if (!node.equals(shipment.pos())) continue;
            if (shipment.destination != null) moving++;
            else if (shipment.cargo.resource() == PipeResource.ITEMS) items += shipment.cargo.amount();
            else if (shipment.cargo.resource() == PipeResource.FLUIDS) fluid += shipment.cargo.amount();
            else other++;
        }
        return new Traffic(moving, items, fluid, other);
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        var list = new ListTag();
        for (var shipment : shipments) {
            var entry = shipment.cargo.save(registries);
            entry.putString("channel", shipment.channel.getName());
            if (shipment.arrived) entry.putBoolean("arrived", true);
            entry.putLongArray("path", shipment.path.stream().mapToLong(BlockPos::asLong).toArray());
            if (shipment.destination != null) {
                entry.putString("side", shipment.destination.side().getSerializedName());
                entry.putString("group", shipment.destination.group());
            }
            list.add(entry);
        }
        for (var entry : unresolved) list.add(entry.copy());
        tag.put("shipments", list);
        return tag;
    }

    static PipeNetwork load(CompoundTag tag, HolderLookup.Provider registries) {
        var network = new PipeNetwork();
        for (var value : tag.getList("shipments", Tag.TAG_COMPOUND)) {
            var entry = (CompoundTag) value;
            var cargo = PipeCargo.load(entry, registries);
            if (cargo == null) {
                network.unresolved.add(entry.copy());
                continue;
            }
            var shipment = new Shipment(++network.nextId, cargo);
            shipment.arrived = entry.getBoolean("arrived");
            shipment.channel = DyeColor.byName(entry.getString("channel"), DyeColor.BLACK);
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
