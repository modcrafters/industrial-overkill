package net.modcrafters.minecraft.industrialoverkill.arborist;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockCollisions;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.modcrafters.minecraft.industrialoverkill.agri.AgriBrainProcessor;
import net.modcrafters.minecraft.industrialoverkill.arborist.ArboristHarvest.HiveProduct;
import net.modcrafters.minecraft.industrialoverkill.waste.FarmSupplies;
import net.modcrafters.minecraft.industrialoverkill.waste.HarvestContainers;
import zone.moddev.mc.lib.machine.feature.ProcessorAction;
import zone.moddev.mc.lib.machine.feature.ProcessorMachine;
import zone.moddev.mc.lib.machine.feature.ProcessorState;
import zone.moddev.mc.lib.machine.feature.Processors;
import zone.moddev.mc.lib.machine.feature.StorageAdmission;
import zone.moddev.mc.lib.machine.feature.StoredProcessor;
import zone.moddev.mc.lib.machine.feature.WorkingArea;
import zone.moddev.mc.lib.machine.neoforge.DefinedMachineEntity;
import zone.moddev.mc.lib.machine.neoforge.FeatureSync;

public final class ArboristProcessor extends StoredProcessor implements StorageAdmission, WorkingArea.Provider {
    public static final int HOP_TICKS = 4;
    // A roughly 60-block oak takes about 20 pecks from the trunk.
    private static final int BLOCKS_PER_CUT_PECK = 3;
    // Six cells in the time Agri-Brain spends travelling to and checking five empty plots.
    private static final int SCAN_UNITS_PER_WORK_TICK = 6;
    private static final int SCAN_UNITS_PER_CELL = 5 * (AgriBrainProcessor.TRAVEL_TICKS + AgriBrainProcessor.PHASE_TICKS);
    static final int ACTION_FE = 100;
    private final ProcessorState.Key<Integer> cutting = mode("cutting", 2, 0);
    private final ProcessorState.Key<Integer> fruit = mode("fruit", 1, 1);
    private final ProcessorState.Key<Integer> sap = mode("sap", 1, 1);
    private final ProcessorState.Key<Integer> hive = mode("hive", 3, 0);
    private final ProcessorState.Key<Boolean> combNext = variables.define("hive_comb_next", Codec.BOOL, false);
    private final Map<ResourceLocation, ProcessorAction> actions = new HashMap<>();
    // Positions for the renderer are relative to the open cell above the rig.
    private final ProcessorState.Key<BlockPos> bird = position("bird", true);
    private final ProcessorState.Key<BlockPos> next = position("next", true);
    // Previous waypoint, departure cell, then up to four upcoming waypoints.
    private final ProcessorState.Key<List<BlockPos>> flightPath = variables.value("flight_path", BlockPos.CODEC.listOf(),
        List.<BlockPos>of(), List::copyOf).synced().define();
    private final ProcessorState.Key<Long> departure = variables.value("departure", Codec.LONG, 0L, UnaryOperator.identity()).synced().define();
    private final ProcessorState.Key<Integer> heading = variables.integer("heading", 0, 5, Direction.SOUTH.get3DDataValue()).synced().define();
    private final ProcessorState.Key<Long> peck = variables.value("peck", Codec.LONG, -100L, UnaryOperator.identity()).synced().define();
    private boolean pecking;
    private final ProcessorState.Key<BlockPos> root = position("root", false);
    private static final ResourceLocation OAK = ResourceLocation.withDefaultNamespace("oak_sapling");
    // The first saves used enum ordinals for oak and birch.
    private static final Codec<ResourceLocation> SPECIES = Codec.withAlternative(ResourceLocation.CODEC, Codec.intRange(0, 1),
        old -> old == 0 ? OAK : ResourceLocation.withDefaultNamespace("birch_sapling"));
    private final ProcessorState.Key<ResourceLocation> species = variables.value("species", SPECIES, OAK, UnaryOperator.identity()).define();
    private final ProcessorState.Key<List<BlockPos>> tree = variables.value("tree", BlockPos.CODEC.listOf(),
        List.<BlockPos>of(), List::copyOf).define();
    // Keep partially harvested trees recoverable even after the crown used to identify them is gone.
    private record DeferredCut(BlockPos root, ResourceLocation species, List<BlockPos> blocks) {
        static final Codec<DeferredCut> CODEC = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("root").forGetter(DeferredCut::root),
            SPECIES.fieldOf("species").forGetter(DeferredCut::species),
            BlockPos.CODEC.listOf().fieldOf("blocks").forGetter(DeferredCut::blocks)).apply(i, DeferredCut::new));
    }
    private final ProcessorState.Key<List<DeferredCut>> deferredCuts = variables.value("deferred_cuts",
        DeferredCut.CODEC.listOf(), List.<DeferredCut>of(), List::copyOf).define();
    private final ProcessorState.Key<Integer> cursor = variables.integer("scan_cursor", 0, Integer.MAX_VALUE, 0).define();
    private final ProcessorState.Key<Integer> scanCell = variables.integer("scan_cell", -1, Integer.MAX_VALUE, -1).synced().define();
    private final ProcessorState.Key<Integer> scanRadius = variables.integer("scan_radius", 0, 128, 0).synced().define();
    private final ProcessorState.Key<Integer> scanWork = variables.integer("scan_work", 0, SCAN_UNITS_PER_CELL - 1, 0).define();

    private enum Job { CUT, CUT_LEAF, PICK, TAP, HIVE, RETURN }
    private record Target(Job job, BlockPos pos) {}
    private Target target;
    private BirdRoute search;
    private Deque<BlockPos> route;
    private final Map<Target, Long> retryAfter = new HashMap<>();
    private final HashSet<BlockPos> failedCuts = new HashSet<>();
    private final HashSet<BlockPos> blockedApproaches = new HashSet<>();
    private BlockPos cutApproach;
    private final Deque<Target> collection = new ArrayDeque<>();
    private BlockPos visitRoot;
    private long lastTick = Long.MIN_VALUE;

    public ArboristProcessor() {
        choices("cutting", cutting, 3);
        choices("fruit", fruit, 2);
        choices("sap", sap, 2);
        choices("hive", hive, 4);
    }

    private ProcessorState.Key<Integer> mode(String name, int max, int initial) {
        return variables.integer(name, 0, max, initial).synced().define();
    }

    private ProcessorState.Key<BlockPos> position(String name, boolean synced) {
        var key = variables.value(name, BlockPos.CODEC, BlockPos.ZERO, UnaryOperator.identity());
        return (synced ? key.synced() : key).define();
    }

    private void choices(String name, ProcessorState.Key<Integer> key, int count) {
        for (int i = 0; i < count; i++) {
            int value = i;
            actions.put(FarmSupplies.id("arborist_" + name + "_" + i), new ProcessorAction(
                (s, c) -> key == cutting || s.get(cutting) == 0,
                (s, c) -> {
                    s.set(key, value);
                    return ProcessorAction.Result.success();
                }));
        }
    }

    @Override public Map<ResourceLocation, ProcessorAction> actions() { return actions; }
    @Override public WorkingArea baseWorkingArea() { return new WorkingArea(-3, 0, -7, 3, 47, -1); }

    public static ArboristProcessor from(Object host) {
        return Processors.find(host, "arborist", ArboristProcessor.class).orElseThrow();
    }

    public BlockPos bird(BlockPos dock) { return dock.offset(variables.get(bird)); }
    public BlockPos next(BlockPos dock) { return dock.offset(variables.get(next)); }
    public List<BlockPos> flightPath() { return variables.get(flightPath); }
    public Direction heading() { return Direction.from3DDataValue(variables.get(heading)); }
    public long peck() { return variables.get(peck); }
    public long departure() { return variables.get(departure); }
    boolean collectionEnabled() { return variables.get(cutting) == 0; }

    public BlockPos scannedBlock() {
        int index = variables.get(scanCell);
        if (index < 0 || executionStatus() != ProcessState.RUNNING) return null;
        var area = baseWorkingArea().expandHorizontal(variables.get(scanRadius));
        var ground = area.snakeBlockAt(machine.position(), machine.blockState().getValue(BlockStateProperties.HORIZONTAL_FACING),
            index % (area.width() * area.depth()));
        var level = machine.level();
        if (!level.hasChunkAt(ground)) return null;
        for (int y = 0; y < area.height(); y++) {
            var floor = level.getBlockState(ground);
            if (TreeVisit.trunk(floor) || floor.is(BlockTags.LEAVES) || !floor.isFaceSturdy(level, ground, Direction.UP)) break;
            ground = ground.above();
        }
        return ground;
    }

    @Override
    public boolean acceptsItem(ProcessorMachine host, String member, ItemStack stack) {
        return switch (member) {
            case "axe/0" -> variables.get(cutting) != 0;
            case "containers/0" -> HarvestContainers.containerHandler(stack) != null;
            case "fruit_shears/0" -> true;
            case "bottles/0" -> stack.is(Items.GLASS_BOTTLE);
            case "saplings/0", "saplings/1", "saplings/2" -> TreeProducts.isSapling(stack);
            default -> false;
        };
    }

    public static boolean open(Level level, BlockPos from, BlockPos to) {
        var a = Vec3.atCenterOf(from);
        var b = Vec3.atCenterOf(to);
        int steps = Math.max(1, (int)Math.ceil(a.distanceTo(b) * 2));
        var previous = a;
        for (int i = 1; i <= steps; i++) {
            var point = a.lerp(b, (double)i / steps);
            if (!clearFlightSpace(level, previous, point)) return false;
            previous = point;
        }
        return true;
    }

    public static boolean clearFlightSpace(Level level, Vec3 from, Vec3 to) {
        var swept = new AABB(from, to).inflate(.34);
        var min = BlockPos.containing(swept.minX, swept.minY, swept.minZ);
        var max = BlockPos.containing(swept.maxX, swept.maxY, swept.maxZ);
        if (level.isOutsideBuildHeight(min) || level.isOutsideBuildHeight(max)
            || !level.getWorldBorder().isWithinBounds(min) || !level.getWorldBorder().isWithinBounds(max)
            || !level.hasChunksAt(min, max) || level.containsAnyLiquid(swept)) return false;
        var collisions = new BlockCollisions<>(level, null, swept, false, (pos, shape) -> pos);
        while (collisions.hasNext()) {
            if (!level.getBlockState(collisions.next()).is(BlockTags.LEAVES)) return false;
        }
        return level.getEntityCollisions(null, swept).isEmpty();
    }

    @Override
    public boolean canStart(ProcessorState state, ProcessorMachine host) {
        return !state.get(bird).equals(BlockPos.ZERO) || !state.get(next).equals(BlockPos.ZERO)
            || host.resources().energy("energy").stored() >= ACTION_FE;
    }

    @Override
    public ProcessState process(ProcessorState state, ProcessorMachine host, int deltaTicks) {
        if (!(host.level() instanceof ServerLevel level)) return ProcessState.IDLE;
        long time = level.getGameTime();
        // Gearboxes can schedule a second work tick. Only the perched scanner uses it.
        if (lastTick == time && state.get(scanCell) < 0) return executionStatus();
        lastTick = time;
        var dock = host.position().above();
        var at = bird(dock);
        var incoming = at;
        var to = next(dock);
        if (!open(level, at, at)) {
            stopScan(host);
            // Growth can replace the cell containing the virtual bird. Recall it without drawing a flight through solids.
            if (!open(level, dock, dock)) return ProcessState.IDLE;
            state.set(bird, BlockPos.ZERO);
            state.set(next, BlockPos.ZERO);
            state.set(flightPath, List.of());
            search = null;
            route = null;
            pecking = false;
            syncFlight(host);
            return ProcessState.RUNNING;
        }
        if (!at.equals(to)) {
            int ticks = WoodpeckerFlight.duration(at, to);
            if (!open(level, at, to)) {
                // If growth interrupts a long leg, resume from the last clear cell already reached.
                for (int t = (int)Math.clamp(time - departure() - 1, 0, ticks); t > 0; t--) {
                    var reached = BlockPos.containing(Vec3.atCenterOf(at).lerp(Vec3.atCenterOf(to), (double)t / ticks));
                    if (open(level, reached, reached)) {
                        at = reached;
                        break;
                    }
                }
                state.set(bird, at.subtract(dock));
                state.set(next, at.subtract(dock));
                state.set(flightPath, List.of());
                search = null;
                route = null;
                syncFlight(host);
            } else {
                if (time - departure() < ticks) return ProcessState.RUNNING;
                state.set(bird, to.subtract(dock));
                at = to;
            }
        }
        var facing = host.blockState().getValue(BlockStateProperties.HORIZONTAL_FACING);
        var area = workingArea();
        var bounds = area.bounds(host.position(), facing);
        if (!state.get(tree).isEmpty() && !enabled(host, Job.CUT)) suspendCut();
        ArboristHarvest.releaseLegacySeed(host.resources());
        boolean powered = host.resources().energy("energy").stored() >= ACTION_FE;
        if (target != null && target.job != Job.RETURN && (!powered || !rootInRange(target, bounds)
            || !enabled(host, target.job))) {
            resetRoute();
            syncFlight(host);
        }
        if (target == null) {
            if (time % 100 == 0) retryAfter.values().removeIf(expiry -> expiry <= time);
            if (powered && !state.get(tree).isEmpty()) target = cutTarget(level, bounds);
            while (powered && target == null && !collection.isEmpty()) {
                var candidate = collection.removeFirst();
                if (enabled(host, candidate.job) && rootInRange(candidate, bounds)) target = candidate;
            }
            if (target == null && !at.equals(dock)) target = available(level, Job.RETURN, dock);
            if (target == null) {
                if (powered && at.equals(dock)) {
                    scan(level, host, area, facing, bounds);
                    return ProcessState.RUNNING;
                }
                stopScan(host);
                return ProcessState.IDLE;
            }
            stopScan(host);
        }
        boolean newRoute = route == null;
        if (newRoute) {
            if (search == null) {
                var goal = target.pos;
                if (target.job == Job.CUT) {
                    cutApproach = chooseCutApproach(level, at, goal);
                    if (cutApproach == null) {
                        defer(level);
                        return ProcessState.RUNNING;
                    }
                    goal = cutApproach;
                }
                var flightBounds = bounds.minmax(new AABB(dock)).minmax(new AABB(at)).minmax(new AABB(goal)).inflate(2);
                search = new BirdRoute(at, goal, target.job != Job.RETURN, flightBounds);
            }
            route = search.flight((a, b) -> open(level, a, b), 96);
            if (route == null) {
                if (search.finished()) {
                    if (target.job == Job.CUT) {
                        blockedApproaches.add(cutApproach);
                        search = null;
                    } else if (target.job == Job.RETURN && open(level, dock, dock)) {
                        // The canopy can also seal all exits around a still-empty flight cell.
                        state.set(bird, BlockPos.ZERO);
                        state.set(next, BlockPos.ZERO);
                        state.set(flightPath, List.of());
                        resetRoute();
                        syncFlight(host);
                    } else defer(level);
                }
                return ProcessState.RUNNING;
            }
        }
        if (!route.isEmpty()) {
            var step = route.removeFirst();
            if (!open(level, at, step)) {
                search = null;
                route = null;
                syncFlight(host);
            }
            else {
                look(at, step);
                state.set(next, step.subtract(dock));
                var path = new ArrayList<BlockPos>(6);
                path.add(incoming.subtract(dock));
                path.add(at.subtract(dock));
                path.add(step.subtract(dock));
                for (var upcoming : route) {
                    if (path.size() == 6) break;
                    path.add(upcoming.subtract(dock));
                }
                state.set(flightPath, List.copyOf(path));
                state.set(departure, time);
                if (newRoute) syncFlight(host);
            }
            return ProcessState.RUNNING;
        }
        var workPoint = target.job == Job.CUT ? cutApproach : target.pos;
        if (target.job != Job.RETURN && at.distManhattan(workPoint) == 1 && level.hasChunkAt(workPoint)) {
            if (!pecking) {
                pecking = true;
                look(at, workPoint);
                state.set(peck, time);
                syncFlight(host);
                return ProcessState.RUNNING;
            }
            if (time - peck() < HOP_TICKS) return ProcessState.RUNNING;
            if (!work(level, host, bounds)) defer(level);
        }
        resetRoute();
        return ProcessState.RUNNING;
    }

    private boolean enabled(ProcessorMachine host, Job job) {
        var inventory = host.resources();
        return switch (job) {
            case CUT, CUT_LEAF -> variables.get(cutting) != 0 && inventory.items("tools").free(0) > 0;
            case PICK -> variables.get(cutting) == 0 && variables.get(fruit) != 0 && inventory.items("tools").free(1) > 0;
            case TAP -> variables.get(cutting) == 0 && variables.get(sap) != 0 && inventory.items("tools").free(2) > 0;
            case HIVE -> variables.get(cutting) == 0 && hiveProduct(host) != null;
            case RETURN -> true;
        };
    }

    private HiveProduct hiveProduct(ProcessorMachine host) {
        int mode = variables.get(hive);
        if (mode == 0) return null;
        var first = mode == 2 || mode == 3 && variables.get(combNext) ? HiveProduct.COMB : HiveProduct.BOTTLE;
        if (first.available(host.resources())) return first;
        var other = first == HiveProduct.BOTTLE ? HiveProduct.COMB : HiveProduct.BOTTLE;
        return mode == 3 && other.available(host.resources()) ? other : null;
    }

    private boolean rootInRange(Target job, AABB bounds) {
        var anchor = job.job == Job.CUT || job.job == Job.CUT_LEAF ? job.pos : visitRoot;
        return anchor != null && bounds.contains(Vec3.atCenterOf(anchor));
    }

    private Target available(ServerLevel level, Job job, BlockPos pos) {
        var candidate = new Target(job, pos);
        return retryAfter.getOrDefault(candidate, 0L) > level.getGameTime() ? null : candidate;
    }

    private void look(BlockPos from, BlockPos to) {
        var delta = to.subtract(from);
        var direction = Direction.fromDelta(delta.getX(), delta.getY(), delta.getZ());
        if (direction != null) variables.set(heading, direction.get3DDataValue());
    }

    private void resetRoute() { target = null; route = null; search = null; pecking = false; }
    private static void syncFlight(ProcessorMachine host) {
        if (host instanceof DefinedMachineEntity rig) FeatureSync.send(rig);
    }
    private void defer(ServerLevel level) {
        if (target.job == Job.CUT && !variables.get(tree).isEmpty()) suspendCut();
        retryAfter.put(target, level.getGameTime() + 100);
        resetRoute();
    }

    private void stopScan(ProcessorMachine host) {
        if (variables.get(scanCell) < 0) return;
        variables.set(scanCell, -1);
        syncFlight(host);
    }

    private void scan(ServerLevel level, ProcessorMachine host, WorkingArea area, Direction facing, AABB bounds) {
        int radius = rangeUpgrades();
        int columns = area.width() * area.depth();
        int index = variables.get(cursor) % columns;
        boolean resized = variables.get(scanRadius) != radius;
        if (resized) {
            index = 0;
            variables.set(cursor, index);
            variables.set(scanWork, 0);
            variables.set(scanRadius, radius);
        }
        if (resized || variables.get(scanCell) != index) {
            variables.set(scanCell, index);
            syncFlight(host);
        }
        int work = variables.get(scanWork) + SCAN_UNITS_PER_WORK_TICK;
        variables.set(scanWork, work % SCAN_UNITS_PER_CELL);
        if (work < SCAN_UNITS_PER_CELL) return;
        variables.set(cursor, (index + 1) % columns);
        if (index == 0) {
            var saved = variables.get(deferredCuts);
            var remaining = saved.stream().filter(cut -> {
                var kind = TreeProducts.forSapling(cut.species);
                return !level.hasChunkAt(cut.root) || kind != null && kind.trunk(level.getBlockState(cut.root));
            }).toList();
            if (saved.size() != remaining.size()) variables.set(deferredCuts, remaining);
        }
        var pos = area.snakeBlockAt(host.position(), facing, index);
        if (!level.hasChunkAt(pos)) return;
        boolean cut = enabled(host, Job.CUT), tap = enabled(host, Job.TAP), pick = enabled(host, Job.PICK);
        boolean tendHives = enabled(host, Job.HIVE);
        if (!cut && !tap && !pick && !tendHives) return;
        for (int y = 0; y < area.height(); y++) {
            var cell = pos.above(y);
            if (level.isOutsideBuildHeight(cell)) continue;
            var state = level.getBlockState(cell);
            if (state.isAir()) continue;
            // A trunk only needs one inspection, at its lowest in-range log.
            if (TreeVisit.trunk(state) && level.getBlockState(cell.below()).is(state.getBlock())) continue;
            if (cut) {
                var kinds = TreeProducts.forLog(state);
                if (!kinds.isEmpty() && selectCut(level, cell, kinds)) return;
                if (TreeProducts.forDecayingLeaf(state) != null) {
                    var candidate = available(level, Job.CUT_LEAF, cell);
                    if (candidate != null) collection.addLast(candidate);
                }
            } else {
                if (tendHives && TreeVisit.readyHive(level, cell, state)) {
                    var candidate = available(level, Job.HIVE, cell);
                    if (candidate != null) {
                        visitRoot = cell;
                        collection.addLast(candidate);
                        return;
                    }
                }
                var stump = TreeVisit.collectingRoot(level, cell, state);
                if (stump != null && bounds.contains(Vec3.atCenterOf(stump))) {
                    selectProducts(level, stump, tap, pick, tendHives);
                    if (!collection.isEmpty()) return;
                }
            }
        }
    }

    private boolean selectCut(ServerLevel level, BlockPos stump, List<OrchardTree> kinds) {
        if (available(level, Job.CUT, stump) == null) return false;
        var saved = new ArrayList<>(variables.get(deferredCuts));
        var previous = saved.stream().filter(c -> c.root.equals(stump) && kinds.stream().anyMatch(k -> k.id().equals(c.species))).findFirst();
        OrchardTree kind;
        List<BlockPos> blocks;
        if (previous.isPresent()) {
            var cut = previous.get();
            kind = TreeProducts.forSapling(cut.species);
            blocks = cut.blocks;
            saved.remove(cut);
            variables.set(deferredCuts, List.copyOf(saved));
        } else {
            kind = null;
            var best = OrchardTree.Plan.EMPTY;
            for (var candidate : kinds) {
                var plan = candidate.plan(level, stump);
                if (!plan.blocks().isEmpty() && (kind == null || plan.leaves() > best.leaves())) {
                    best = plan;
                    kind = candidate;
                }
            }
            if (kind == null) return false;
            blocks = best.blocks();
        }
        variables.set(root, stump);
        variables.set(species, kind.id());
        variables.set(tree, blocks);
        failedCuts.clear();
        blockedApproaches.clear();
        return true;
    }

    private void selectProducts(ServerLevel level, BlockPos stump, boolean tap, boolean pick, boolean tendHives) {
        var visit = TreeVisit.inspect(level, stump);
        visitRoot = stump;
        if (tap && SapCooldowns.in(level).ready(stump, level.getGameTime())) {
            for (var point : visit.taps()) {
                var candidate = available(level, Job.TAP, point);
                if (candidate != null) collection.addLast(candidate);
            }
        }
        if (pick) for (var pod : visit.fruits()) {
            var candidate = available(level, Job.PICK, pod);
            if (candidate != null) collection.addLast(candidate);
        }
        if (tendHives) for (var pos : TreeVisit.attachedHives(level, stump)) {
            var candidate = available(level, Job.HIVE, pos);
            if (candidate != null) collection.addLast(candidate);
        }
    }

    private void suspendCut() {
        var stump = variables.get(root);
        var saved = new ArrayList<>(variables.get(deferredCuts));
        saved.removeIf(c -> c.root.equals(stump));
        saved.add(new DeferredCut(stump, variables.get(species), variables.get(tree)));
        variables.set(deferredCuts, List.copyOf(saved));
        variables.set(tree, List.of());
        failedCuts.clear();
    }

    private Target cutTarget(ServerLevel level, AABB bounds) {
        var kind = TreeProducts.forSapling(variables.get(species));
        var stump = variables.get(root);
        if (!level.hasChunkAt(stump) || !bounds.contains(Vec3.atCenterOf(stump))) {
            suspendCut();
            return null;
        }
        if (kind == null || !kind.trunk(level.getBlockState(stump))) { variables.set(tree, List.of()); return null; }
        return new Target(Job.CUT, stump);
    }

    private BlockPos chooseCutApproach(ServerLevel level, BlockPos at, BlockPos stump) {
        if (!blockedApproaches.contains(stump) && hasOpenFace(level, stump)) return stump;
        var kind = TreeProducts.forSapling(variables.get(species));
        if (kind == null) return null;
        return variables.get(tree).stream()
            .filter(p -> p.getY() == stump.getY() && !blockedApproaches.contains(p) && !failedCuts.contains(p)
                && level.hasChunkAt(p) && kind.canopy(level.getBlockState(p)) && hasOpenFace(level, p))
            .min(Comparator.comparingDouble(at::distSqr)).orElse(null);
    }

    private static boolean hasOpenFace(ServerLevel level, BlockPos block) {
        for (var direction : Direction.values()) {
            var face = block.relative(direction);
            if (open(level, face, face)) return true;
        }
        return false;
    }

    private boolean cutFromTrunk(ServerLevel level, ProcessorMachine host, AABB bounds) {
        if (!target.equals(cutTarget(level, bounds))) return false;
        var kind = TreeProducts.forSapling(variables.get(species));
        var stump = target.pos;
        var pending = new ArrayList<>(variables.get(tree));
        if (!cutApproach.equals(stump)) {
            if (!kind.canopy(level.getBlockState(cutApproach)) || !pending.remove(cutApproach)) return true;
            pending.addFirst(cutApproach);
        }
        int seeds = 1;
        if (variables.get(cutting) == 1 && kind.timber().wideTrunk())
            seeds = (int)pending.stream().filter(p -> kind.plantingSite(level, p, stump)).limit(4).count();
        int attempts = 0;
        for (var it = pending.iterator(); it.hasNext() && attempts < BLOCKS_PER_CUT_PECK;) {
            var pos = it.next();
            if (pos.equals(stump) && pending.size() > 1) break;
            if (failedCuts.contains(pos) || !level.hasChunkAt(pos)) continue;
            var block = level.getBlockState(pos);
            if (!kind.trunk(block) && !kind.canopy(block)) {
                it.remove();
                continue;
            }
            if (!enabled(host, Job.CUT) || host.resources().energy("energy").stored() < ACTION_FE) break;
            attempts++;
            if (ArboristHarvest.cut(level, host, pos, stump, block, kind, variables.get(cutting) == 1, seeds)) {
                it.remove();
                blockedApproaches.clear();
            } else {
                failedCuts.add(pos);
            }
        }
        variables.set(tree, List.copyOf(pending));
        // An inaccessible block keeps the stump and the unfinished plan for a later visit.
        return pending.isEmpty() || attempts > 0;
    }

    private boolean belongsToVisit(ServerLevel level, BlockPos pos, Job job) {
        if (visitRoot == null || !level.hasChunkAt(visitRoot)
            || !visitRoot.equals(TreeVisit.collectingRoot(level, visitRoot, level.getBlockState(visitRoot)))) return false;
        var visit = TreeVisit.inspect(level, visitRoot);
        return (job == Job.TAP ? visit.taps() : visit.fruits()).contains(pos);
    }

    private boolean work(ServerLevel level, ProcessorMachine host, AABB bounds) {
        var pos = target.pos;
        var state = level.getBlockState(pos);
        switch (target.job) {
            case PICK -> {
                if (!belongsToVisit(level, pos, Job.PICK)) return false;
                var rule = state.getBlockHolder().getData(TreeProducts.FRUIT);
                var after = rule == null ? null : rule.pick(state);
                return after != null && ArboristHarvest.pick(level, host, pos, state, after, rule.drop());
            }
            case TAP -> {
                var rule = state.getBlockHolder().getData(TreeProducts.SAP);
                var cooldowns = SapCooldowns.in(level);
                if (rule == null || !belongsToVisit(level, pos, Job.TAP)
                    || !cooldowns.ready(visitRoot, level.getGameTime()) || !ArboristHarvest.tap(level, host, pos, rule)) return false;
                collection.removeIf(candidate -> candidate.job == Job.TAP);
                cooldowns.tapped(visitRoot, level.getGameTime() + rule.cooldown());
                return true;
            }
            case CUT -> {
                return cutFromTrunk(level, host, bounds);
            }
            case CUT_LEAF -> {
                var kind = TreeProducts.forDecayingLeaf(state);
                return kind != null && kind.detached(level, pos) && ArboristHarvest.cut(level, host, pos, null, state,
                    kind, variables.get(cutting) == 1, kind.timber().wideTrunk() ? 4 : 1);
            }
            case HIVE -> {
                if (visitRoot == null || !level.hasChunkAt(visitRoot)
                    || !pos.equals(visitRoot) && !TreeVisit.attachedHives(level, visitRoot).contains(pos)) return false;
                var product = hiveProduct(host);
                if (product == null || !ArboristHarvest.harvestHive(level, host, pos, product)) return false;
                if (variables.get(hive) == 3) variables.set(combNext, product == HiveProduct.BOTTLE);
                return true;
            }
            default -> { return false; }
        }
    }
}
